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
exactly what that means and what was checked. It does not add a second damage path: `damage inject`
queues one server-origin internal-secondary `DamageRequest` through the already-composed P7/P8 damage
driver. It is an explicit local-failure stimulus for exercising a powered component's
damaged-but-not-destroyed state behind a live shield field; the real material profile,
component-strike rule, resolver, and commit still determine the outcome. The command carries the
fixed server-automation principal `actor:1`, so a server owner must explicitly grant that actor
against the target in `voidcraft/damage-claims.txt`; it cannot name a component key, health value,
or final state. Fault injection here is scoped to existing systems:
reactor cooling damage, bounded pipeline damage, breaker and priority changes, actuator
power-fraction overrides, and synthetic shield impacts.

## Collision test range (`collide`)

Issue #659 adds scripted drop, ram, graze, rest, material plates, terrain targets, moving/spinning targets,
recording and reset through the existing developer/permission gate. See [the command reference and report
contract](collision-range.md). `scripts/collision-range-smoke.sh` runs the dedicated-server acceptance cases;
`scripts/gate-failure-experiments.sh --collision-only` proves a silently halved launch fails the live judge.
These scripts own Gradle's build outputs while running. No damage or production contact witness is added.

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

The optional `/voidcraftdev setting` panel stores each player's block-placement popup preference
in the world. **The saved preference is ignored whenever developer commands are disabled**:
the default orientation picker remains ON, even after a restart from a developer-enabled
world where the player had switched it OFF. Switching developer commands back ON restores
that player's saved preference. The client always waits for the server's acknowledgement
before changing the popup switch. Rejected requests send back the effective server state;
ordinary placement and the empty-hand sneak-right-click orientation editor remain separate.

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

The same flag now covers three classes of message, not just binding:

- **binding and seating** (`BridgeStationDiagnostics`) — why a console block bound no station, or
  refused to seat an operator who right-clicked it;
- **command submission** (`BridgeStationDiagnostics.reportCommand`) — what stages 0 to 3 answered
  when a key was pressed, and a rejection also reaches the operator's action bar;
- **command application** (`StationCommandDiagnostics`) — what stages 5 to 10 decided a tick later,
  which is where no control lease, a superseded ship handle, a proximity recheck, a token held by
  another seat, a stale sequence, and a rate limit all land. A console never sees these: it has
  already been told its submission was accepted. Without this they were invisible on a production
  server, because the bus and the protocol are both composed without a journal there — which is
  exactly how a Forward that was refused and a Forward that was applied to no effect came to look
  identical.

Each is reported once per cause per console or session, so a change is always a new line and a
steady failure is not twenty a second.

Nothing here logs at `WARN` or above, on purpose: a console block placed in the ordinary world
legitimately owns no ship, and a decorative console is not a fault.

[`scripts/station-binding-smoke.sh`](../scripts/station-binding-smoke.sh) drives the whole flow
against a real dedicated server — spawn a fixture ship, place all six console blocks
(`voidcraft:helm_console`, `voidcraft:engineering_console`, `voidcraft:tactical_console`,
`voidcraft:science_console`, `voidcraft:captain_console`, and `voidcraft:damage_control_console`,
Issue #135) at shipyard coordinates, and assert that `/voidcraftdev inspect station` reports all
six bound at their own ship-local cells — a full bridge built from blocks alone.

[`scripts/helm-flight-smoke.sh`](../scripts/helm-flight-smoke.sh) is its flight counterpart. It
spawns a real ship, installs the rig on it, and asserts what a headless server can honestly
establish: that the rig read the hull's real mass from the engine and rated its thrust from it
rather than falling back to the unsized floor, that the resulting forward bank out-pushes the
hull's own weight, and that `/voidcraftdev inspect flight` reaches a live physics body Valkyrien
Skies has not pinned static. It stops there on purpose. Pressing Forward needs a control lease, a
lease needs a station session, and a physical session needs a real player entity within
`StationPolicy.proximityMetres` of the console — so the button half is proved by
`HelmForwardPublishedWrenchTest` (the real station pipeline, `CommandEnvelope` to published
`ActuatorFrame`) and `HelmManeuversTest` (console key to intent) instead, and observing actual
motion needs the client walkthrough below.

## Command reference

Every `<ship>` argument accepts either the literal `here` (the ship managing the chunk under the
invoking player) or a decimal ship id (as printed by `ship list` or any inspect/mutation reply).
Component and reactor/actuator ids are the decimal values `inspect component <ship>` prints next to
each `component#N`.

| Command | What it does |
|---|---|
| `/voidcraftdev setting` (also `settings`) | Opens the Voidcraft-styled personal developer settings panel. The **Orientation popup on block placement** switch defaults ON; OFF places directional Voidcraft blocks normally, using the facing from the vanilla placement context. It does **not** disable the separate sneak-right-click/empty-hand editor on an already placed block. The other switches operate existing client accessibility controls: reduced motion, reduced flashing, color-safe palette, and text labels. Player popup choices persist in `<world>/voidcraft/dev-ui-settings.json` and synchronize when joining; client accessibility choices persist in `config/voidcraft-accessibility.json`. Player-only, level 4, and requires `-Dvoidcraft.devCommands=true`. |
| `/voidcraftdev ship list` | Lists every currently active ship id. |
| `/voidcraftdev ship here` | Reports the ship under the invoking player, or refuses if not standing on one. |
| `/voidcraftdev ship spawnfixture` | Builds a deterministic 7×7 stone plate six blocks in front of the invoking player and assembles it into a real Valkyrien Skies ship. Player-only. See below. |
| `/voidcraftdev ship spawnfixture <x> <y> <z>` | The same, with the plate's centre block given explicitly, so it works from the server console. |
| `/voidcraftdev ship spawn <endeavour\|endeavour2\|endeavour3\|endeavour4\|endeavour5\|resolution\|resolution2\|resolution3\|resolution4\|resolution5\|drone\|strake\|halcyon\|tempest\|cosco\|bastion\|horizon\|thessaly\|concordance\|aeternum>` | Builds a whole ship beside the invoking player on clear ground: the sandbox's *Endeavour* (every console, light phasers and light tractor, her starboard airlock minded as you walk up, her cores capped at 450 W), her four refits (`endeavour2` CAPITAL, `endeavour3` STANDARD, `endeavour4` SUPERCAPITAL, `endeavour5` STRATEGIC), the five [Resolution variants](uss-resolution.md), the sandbox's shielded target drone, the *USS Strake* (STANDARD ~10k blade escort with phasers and tractor; [`uss-strake.md`](uss-strake.md)), the single-seat *Halcyon* runabout flown from one Conn seat ([`halcyon.md`](halcyon.md)), the capital *USS Tempest* (the sandbox's plan, streamed build, automatic doors and split buses, her airlocks minded; [`uss-tempest.md`](uss-tempest.md)), the million-block [USS Cosco](uss-cosco.md), the capital assault warship *USS Bastion* ([`uss-bastion.md`](uss-bastion.md)), the four-deck standard cruiser *USS Horizon* ([`uss-horizon.md`](uss-horizon.md)), the supercapital *USS Thessaly* ([`uss-thessaly.md`](uss-thessaly.md)), the strategic flagship *USS Concordance* ([`uss-concordance.md`](uss-concordance.md)), or the strategic dreadnought *USS Aeternum*, which is not release-ready yet ([`uss-aeternum.md`](uss-aeternum.md)). It does **not** start, stop or touch a running scenario or any ship one holds, so it works during `scenario sandbox`, `fleet` and the rest, aboard the USS Cosco included. See "Spawning a ship beside you" below. Every kind is listed when an unknown one is named. |
| `/voidcraftdev ship spawn <kind> <x> <y> <z>` | The same, beside a named point, so it works from the server console. |
| `/voidcraftdev ship spawned` | Lists the ships `ship spawn` made, numbered, with each one's ship id and whether it is built or still building. |
| `/voidcraftdev ship despawn <number\|all>` | Takes a spawned ship away with her pad and every chunk her build force-loaded. Only ships `ship spawn` and `ship copy` made; a scenario's ships go with `scenario stop`. |
| `/voidcraftdev ship select <here\|id>` | Remembers a ship, any ship, as *your* ship to copy next (the selection is per operator, kept until the server stops). Bare `ship select` says what you have selected. |
| `/voidcraftdev ship copy` | Builds a second, independent ship from the blocks your selected ship holds *now*, beside her: every block you added, removed or changed since she was spawned or assembled, with its type, facing and built state. Nothing of her runtime state comes with it, and her components are discovered afresh. See "Copying a ship" below. |
| `/voidcraftdev ship copy <here\|id>` | The same, naming the ship directly and leaving your selection alone. Works from the server console with an id. |
| `/voidcraftdev ship space <here\|id> [<x> <y> <z>]` | Sends the ship (the one you stand on, or by id) and every player standing aboard her to `voidcraft:space`: by default in front of the Cradle, where `space go` arrives, each later send this run past the one before; with a point, her world anchor goes there. She keeps her rotation and comes to rest, keeps her ship id, and each player is put back where they stood on her deck. A developer fixture with no crash recovery. See "Sending a ship to space" below (Issue #745). |
| `/voidcraftdev ship overworld <here\|id> [<x> <y> <z>]` | Brings the ship and every player standing aboard her back to the Overworld by the same move: with no point, to where `ship space` took her from this run; with a point, her world anchor goes there. |
| `/voidcraftdev ship space status` | How the last `ship space` or `ship overworld` went: arrived (where, after how many ticks, how many players were put back), still on her way, or why she did not reach space. |
| `/voidcraftdev fixture cascade <ship>` | Builds Issue #31's canonical multi-deck cascade hull, as real blocks, on the untouched 7×7 plate `ship spawnfixture` made: six decks, a layered starboard flank, a Deck 6 centreline bulkhead with a powered blast door, two power trunks off a four-reactor plant, Deck 6 starboard fed through one critical conduit, and Helm, Engineering, and Damage Control consoles on Deck 1. Committed through `ShipBlockPort.commit`; **no component is registered** — discovery authors all of them. The reply names the shipyard cells of the aim point, critical conduit, thrusters, door, and Deck 6 samples, and the world point a shooter aims at. Refuses (`NOT_A_FRESH_PLATE`) anything but the bare plate, and (`REGION_NOT_RESIDENT`) a plate whose shipyard chunks are not loaded — `forceload` them. See "Firing at a hull on a live server" below. |
| `/voidcraftdev fixture install <ship>` | Registers a deterministic 12-component, 2-station rig on the ship (see below). Refuses if one is already installed. |
| `/voidcraftdev fixture remove <ship>` | Removes exactly the components and stations `fixture install` created. Refuses if none is installed. |
| `/voidcraftdev fixture reset <ship>` | `remove` then `install`, minting fresh identities. |
| `/voidcraftdev inspect ship <ship>` | Lifecycle state, transform, and kinematics. |
| `/voidcraftdev inspect component <ship>` | Every live component: type, health, operating state, revision, the ship-local cell it occupies, the ship-local `forward=` axis it faces, and — when it was authored from a placed block rather than from the fixture rig — `from=<block>@<cell>`, the block it came from; then `topics=` (what this component's rule promised to tell downstream) and `queued=` (how many of those consequences are still queued). The header line adds `refusedSamples=`: how many sampled cells a discovery rule declined to author for this ship. A refused cell authors no component, so it appears on no line below — without that number a bank of blocks a rule would not author looks exactly like no blocks at all. It is a rate rather than a population; discovery re-evaluates every cell on every revalidation. The axis is on this line because of Issue #130: until a thruster's thrust axis came from the way its block was placed, every discovery rule authored the same `(0,1,0)` and there was nothing to look at. It is now the first thing to check when a hand-built ship accelerates toward the wrong heading. A light or capital component (Issue #271) carries ` class=LIGHT` or ` class=CAPITAL` right after its type; a standard one carries nothing, so every line a script matched before classes existed reads exactly as it did. See [`component-classes.md`](component-classes.md). |
| `/voidcraftdev inspect component <ship> <type>` | The same lines, only for components of one type id (for example `voidcraft:power/generator` or `voidcraft:weapon/spinal_mount`), with its own `live=`/`shown=`/`truncated=` header. The unfiltered listing is capped, and a fitted combat hull carries more components than the cap, so a script that needs a mount's id — or a person looking for one reactor among the conduits — asks for the type instead. Added for Issue #171's live engagement (`scripts/combat-scenario-smoke.sh`). |
| `/voidcraftdev inspect atmosphere <ship>` | Compartment topology **and gas**: rooms with volume, boundary faces, pressure in pascals, oxygen percentage, and any life-support units serving them (marked `STARVED` when they are drawing less than they asked for); apertures with kind, state, area, endpoints, and vacuum flag; the published version against the mirror version, the dirty and ownership flags, the queued-cell backlog, the durable breach count, and what last marked the mirror dirty. One ship-level line reports whether the last atmosphere solve ran or degraded and by what reason, the active compartment and connection counts, and the tick's ledger ΓÇö moles vented to space and moles added and scrubbed by life support. Reach for this when a room reports the wrong volume, a breach will not clear, or a room is not being kept breathable: the ledger line says whether gas is leaving faster than life support can replace it, and the `DEGRADED` reason says when the solve declined to run at all. Issue #128 makes the sealing palette and both one-cell door blocks placeable; see [`docs/atmosphere-blocks.md`](atmosphere-blocks.md) for the hand-built compartment walkthrough. |
| `/voidcraftdev inspect airlock <ship>` | Every airlock controller on one hull: the cycle's phase (`IDLE`, `EQUALISING`, `UNLOCKED`, `RESEALING`), which side it is working toward, why it is not advancing (`AirlockStall`), how long it has been in this phase, the pump's demanded and served watts, the lock and the compartment beside it with their pressures, the two apertures the layout resolved, the moles the pump moved this tick, and **the last interlock decision with the numbers that reached it** — verdict, differential, both sides, and the rating. A parked lock reports no rooms, because a cycle that is not running resolves no topology; the command resolves the layout on demand for that row instead, so an idle line still says whether the block is standing in a lock at all. Reach for this when a lock will not let anyone through: a pump with no watts, a room with no air to spare, and a door that is not allowed to open yet all look identical from inside the lock. See [ADR-0049](decisions/0049-pressure-interlock-airlock-cycle-and-exterior-access.md). |
| `/voidcraftdev inspect hazard <ship>` | Retained authoritative fires and their causal damage source, changed tick, severity, cell, derived `SUPPRESS_HAZARD` work, and whether the active-fire budget was exhausted. This reads the bounded server view; it never samples a hull or asks a client to explain a fire. |
| `/voidcraftdev inspect condition <ship>` | ADR-0068's one ship condition exactly as every bridge surface reads it: the level, every cause (level, kind, subject; first 24), the intact equipment the allocation left unfed and why (never a repair task), and Damage Control's task list. The command for "why is she not NOMINAL" and "did the repair bring her back". |
| `/voidcraftdev inspect status <ship>` | ADR-0121's authoritative combat status: `OPERATIONAL`, `MISSION_KILLED` or `DESTROYED` and since which tick, its cause in one line, what she has fielded (capabilities, the most generators, the peak block count), the block count at the last derivation, a power loss still held in its 20-tick grace, and every listed piece of lost core equipment with the tick, ship and cause reference of the damage that struck it. The command for "why does ENGAGE ALL leave her alone" and "why did the fleet battle end". |
| `/voidcraftdev status reset <ship>` | Returns a ship's combat status to a fresh, operational record: nothing fielded, nothing lost, her structure counted again from what she holds now. The way back from a status that should not stand (a fixture rebuilt over a hull saved `DESTROYED`). It changes no block, component or power state; `inspect status` reads the result. |
| `/voidcraftdev inspect power <ship>` | Power network topology, isolation, and backlog. |
| `/voidcraftdev inspect reactor <ship>` | Reactor mode, heat, coolant, and network load. |
| `/voidcraftdev inspect shield <ship>` | The field box the bank classifies against (a `field:` line: centre in ship space and half extents, which a capital hull's presentation and the explosion smokes read), then all six shield regions: charge, capacity, frequency, emitters, last hit. Then one `power <REGION>:` line a face from the last power step: charge against the nominal capacity its operational emitters' classes give, overcharge, heat, stress, operational emitters, demanded and delivered watts and the worst shed reason, which is where a face that will not fill or will not grow with its emitters is read. |
| `/voidcraftdev inspect environment <ship>` | The ship's last stellar sample: hull and interior temperature, thermal band, representative dose and rate, solar multiples, radiation index, shield block, radiation band and the nearest star. A ship that has not been sampled this boot prints the temperatures restored from `<world>/voidcraft/environment/`. Shield block is the permille the last sample's allocation bought. |
| `/voidcraftdev inspect propulsion <ship>` | Requested/achieved wrench and per-actuator state. |
| `/voidcraftdev space go [<x> <y> <z>]` | **Takes you to space.** Puts the player who runs it in `voidcraft:space`, at the position given (`~` is relative to where the command is run from, which for `execute as <player> run` is the console's spawn, so use `execute as <player> at <player> run voidcraftdev space go ~ ~ ~`) or, with none, at the default arrival `(150000.5, 128.5, 3000.5)`: on the edge of the default pack's Cradle (the disc is 3 km across), 2.9 km from its waystation and turned to face it, where the live proofs look at the sky from. It moves one player and changes nothing else (no game mode, no item, no ship); a player riding something is dismounted and the vehicle stays where it was, and a sleeper is woken. They are as weightless there as anyone (ADR-0107), **and in survival or adventure without a sealed space suit vacuum hurts within seconds** (the reply says so), so use `gamemode creative` or a suit. Refused, in one line, from a console (there is no player to move), when `voidcraft:space` is not loaded, for a position outside the dimension's world border or heights (`y` -384 to 639), and for a position that is not a number. **Back:** `/voidcraftdev space back [<x> <y> <z>]` (below), or vanilla's `/execute in minecraft:overworld run tp @s <x> <y> <z>`. The sky is told only inside the sector envelope (6.5 million metres on each axis): beyond it the server omits it. `scripts/space-realization-smoke.sh` asserts the default arrival, the dimension and the facing with a real client. |
| `/voidcraftdev space back [<x> <y> <z>]` | **Takes you home.** Puts the player who runs it in `minecraft:overworld` at the position given (`~` as for `space go`) or, with none, at their own respawn point when that is in the overworld, else the overworld's world spawn. Like `go` it moves one player and nothing else (no game mode, item or ship), dismounts a rider and wakes a sleeper, keeps their facing and ends their fall. Refused from a console, for a position outside the overworld's border or heights, or not finite. Works from any dimension. |
| `/voidcraftdev space stats` | ADR-0025's space runtime on this server (Issue #37): observers in `voidcraft:space` and their sectors, tracked ships, active sectors, registry revision and body count; `space cost:` the runtime's own tick cost (p50/p95/max µs); `space sky:` sky projections sent, bytes, bytes a tick, and the largest single projection; `server:` the last 100 ticks' mspt p50/p95/max and heap (vanilla's own tally, which ends **before** Voidcraft's end-of-tick work, the space step included); `server whole tick:` (Issue #38 slice 4) the wall time of the whole tick, from Voidcraft's start-of-tick listener to the end of its end-of-tick listener, over the ticks since the last reset (at most 1,200): p50, p95, max and how many went over 50 ms; `server chunks loaded:` (Issue #38 slice 4) the chunks each dimension holds in memory, the ticketed ones of every ship and object included and chunks held at a lower status than full; and, since Issue #38, the `space content:` and `space content cache:` lines of `space content status`. `scripts/space-live-run.sh` reads it at every stage. |
| `/voidcraftdev space stats reset` | Starts a new measurement window for `space stats`. |
| `/voidcraftdev space content status` | What the space content is (Issue #38, [ADR-0109](decisions/0109-space-content-framework.md)): `space content:` the admitted types, regions, distributions and curated objects, the objects they are expected to place (`addressable`), the pinned placement `generation`, whether `procedural` placement is on, the content `fingerprint` and `revision`; `space content cache:` planned cells held against capacity, hits, misses and hit rate, the cells the last interest query visited and how often one stopped at its cap; whether an operator file exists, and the `Voidcraft space band:` line (the pinned generation's band and whether the dimension holds it). See [`space-content.md`](space-content.md). |
| `/voidcraftdev space content reload` | Re-reads `<world>/voidcraft/space-content.json`, validates everything first, and swaps the content in only if it validates. A file refused whole, or one that declares something and admits none of it (an element the parser dropped counts as declared, so a file whose every element had a typo is not an empty file), leaves the previous content in place and says so. The reply shows the first 20 things the parser dropped and the first 20 the catalog refused, each list ending in a count of the rest; the server log has every one. |
| `/voidcraftdev space objects near [<radius> [<limit>]]` | The content objects within `<radius>` metres (default 500, at most 4,000) of **you**, nearest first, at most `<limit>` of them (default 40, at most 500): key, class, distance, apparent size, the level of detail that size earns, and whether this observer is told about it and, if not, why (`beyond this type's individual range`, `below the visibility floor`, `cut by the per-observer cap`, or `cut by the cell budget ... or the per-observer cap` when the interest query ran out of cells). Whether an object is *told* comes from the same interest a real sky is built from, so it cannot disagree with what is sent. The *list* is the interest's own ring walk, nearest cells first and fair across distributions, under the `cells_per_query` budget a real query has (4,096 by default, at most 16,384); when it runs out of cells the reply ends with an `(incomplete: ...)` line and the farthest objects are not listed. Asking changes no counter and fills no cache. Since slice 3 a hidden anomaly is listed as `hidden: told only to a player who has entered its field` (from the console the verdict is for an observer who has discovered nothing and is aboard nothing, which is all a position can say; run by a player it is for **that player**: what they have discovered, and their own ship is not told to them), a tracked vessel as `tracked, bound to ship#<n>; told to this observer` or why not, and an object exactly at your position is listed (distance 0). |
| `/voidcraftdev space objects inspect <namespace:path>` | Everything the server knows about one key: a region (centre, radius, its distributions), a type, a curated object, or a procedural object, which is **planned afresh from the pin and never invented**: its position, radius, seed, sector, and your distance and level of detail. Since Issue #38 slice 2 an object also reads an `activation:` line (its state and cause, how long, how many chunks it holds, or `DISTANT`), a `record:` line (realized or begun and not finished, modified by a player or not, and the radius, seed and centre block it was built at, which can differ from the plan after an edit) and, for a derelict, one `chest at (x, y, z)` line per chest with its stacks, so loot can be found with `data get block`. A key from another generation says which generation this world is pinned to, and a key that names nothing says why. Since slice 3 an anomaly reads a `field:` line (its radius, the 0.30 m/s^2 push and the horizontal direction it pushes in, which is a pure function of its seed, so the line is also how a test knows which way to look) and a `hidden until a player enters its field; discovered by <n> player(s)` line instead of an activation, and a **vessel** key reads `vessel <key>: declared, look <look>, naked-eye range <m> m` and whether it is bound, and to what, and where that ship resolves. |
| `/voidcraftdev space activity` | What is made real (Issue #38 slice 2, [ADR-0109](decisions/0109-space-content-framework.md) D6 and D7). `space activity:` the tick, objects held against the cap, how many are deferred, chunks kept resident against the ticket cap, durable object-state records against the cap that discoveries and vessel bindings share (`space discoveries` shows the cap's whole use), and how many are realized, modified, or for a generation this build lacks. `space placer:` the jobs queued, the blocks-a-tick budget, **the most blocks written in one tick** (never above the budget), blocks written and cells examined in total, and ticket renewal sets. `space causes:` each of the thirteen causes and how many times it was the reason for a decision (activations, entries into hysteresis or grace, deferrals, refusals, evictions, and ticks stalled on the placer's budget, on a chunk that is not loaded or on a player or hull in the way). Then one line per tracked object, held ones first and at most 100 (then `... and N more objects, not listed`): `key class state cause since=<tick> chunks=<n> resident=<n> realized=<b> modified=<b> job=<examined>/<cells> placed=<n> : <why>`, and the last 64 events (`tick key FROM->TO CAUSE detail`), which include every deferral, refusal and eviction. Reach for it when a rock never appears (`DEFERRED` with its cause: a cap, or `ADMISSION_REFUSED` with the reason it cannot be built or that its build failed; `ACTIVATING` with `BUDGET_BACKLOG`, `CHUNKS_NOT_RESIDENT` or `OCCUPIED`; `DEFERRED` with `BAND_NOT_IN_DIMENSION`: the dimension does not hold the world's band), when something is built that should not be, or to see what a reload's lowered cap did. |
| `/voidcraftdev space bodies` | Every celestial body as the sky draws it (Issue #40, [ADR-0168](decisions/0168-planet-category-visuals-lod-and-diagnostics.md)): its kind and surface category, whether its look was **admitted** or **refused** (a refused look is drawn at the body's true radius), its frame centre and drawn radius, its spin, tilt and the angle it is turned to at this server tick, its night side's light, and, from where you stand, how many degrees across it is and what the server would really tell an observer there: its level of detail and whether it keeps a presentation under the per-sky cap of seven, or that it is not told at all (outside the sectors the server considers, or below the visibility floor). Every look `VisualClearance` refused follows as a `look refused:` line with its reason. |
| `/voidcraftsky` | A **client** command (no permission, nothing asked of the server): what this client's last frame did with each planet, moon and star, and why (Issue #40, [ADR-0168](decisions/0168-planet-category-visuals-lod-and-diagnostics.md)). Per body: surface category, depth rank, pixels across, the level of detail it got (`DISC`, `SIMPLE`, `FULL`), what became of it (`CUBE`, `STAR`, a plain disc because it is too small, because a setting caps it there, because cube bodies are off, because its shader or its map is not ready or failed, or **culled** off screen or behind a nearer body), the angle it was turned to and the game time the frame saw; the same for the viewscreen's nested pass; the textures held; and why the last sky the server sent was refused, if it was. |
| `/voidcraftdev space objects verify <namespace:path>` | One line: `space verify <key>: expected=N present=M missing=K unloaded=U realized=<b> modified=<b>`: how many blocks the object's blueprint places and how many the world holds, read only. `unloaded` counts cells in a chunk that is not loaded (it could not be judged), so an object nobody holds reports them. It refuses an object whose box is over 4,000,000 cells (a synchronous scan is work on the server thread), says so for an object whose realization has not begun or that cannot be built (`the object cannot be built, so there is nothing to compare: ...`), and says which key names nothing. After a restart, an object a player touched shows the blocks they mined as `missing` (a lost chunk is refilled, but never a mined cell) and an untouched one shows none. |
| `/voidcraftdev space discoveries [<player>]` | Who has discovered which hidden object (Issue #38 slice 3, [ADR-0109](decisions/0109-space-content-framework.md) D9). One summary line, `space discoveries: records=<n> players=<n> noLongerDeclared=<n> refusedAtCap=<n> durable=<used>/<capacity>`, then one line per player with how many they found (`  <name> (actor#<n>): <k> discovered`; the first 100, then `  ... and <n> more`); with a player name (an online player, case-insensitive) one line per object (`  <name> (actor#<n>) discovered <key>`, or `... has discovered nothing`). `records` is every discovery the server holds, `noLongerDeclared` the ones whose object the content no longer declares (kept and written back), `refusedAtCap` how many (player, object) pairs a full durable cap refused since the server started, **each counted once per connection** (a player who leaves the dimension and comes back is counted again; staying in a field is not counted every tick), and `durable` the shared cap's use (object state, discoveries and vessel bindings together). A player who is offline is shown by actor number. Read only, and it changes no counter. |
| `/voidcraftdev space vessels` | Each declared vessel and each bound key that is no longer declared (Issue #38 slice 3, D11). One summary line, `space vessels: declared=<n> bound=<n> tracked=<n> outsideEnvelope=<n> nakedEyeRange=<m>`, then a line per vessel (the first 100, then `  ... and <n> more`): `<key> declared ship#<n> resolves at (<x>, <y>, <z>) extent radius <r> m` (the ship was read through the Ship API on the last pass), `<key> declared ship#<n> does not resolve: not loaded, destroyed, in another dimension or outside the envelope` (the binding is kept and tracks again when it does), `<key> declared unbound`, or `<key> NOT DECLARED ship#<n> kept, and tracked again if declared` (its ship is not read through the Ship API while the vessel is undeclared). |
| `/voidcraftdev space vessels bind <namespace:path> <ship>` | Binds a **declared** vessel to the ship `ship list` prints, which must exist now. The reply is one line: `bound <key> to ship#<n>`, `<key> is already bound to ship#<n>` (harmless), or a refusal: `no vessel <key> is declared; declare it under "vessels" in space-content.json and reload`, `<key> is bound to ship#<m>; unbind it first`, `ship#<n> is already bound to <other>, and a hull is one vessel`, or `the durable record cap is full (STATE_CAP); nothing was bound`. A ship number of 0 or less, or a key with a character a resource location cannot have, is refused by the command parser and calls nothing. A key with no namespace is not: the game reads `harness` as `minecraft:harness`, which is not a declared vessel, so the reply is the `no vessel ... is declared` refusal. This is how an operator or a test binds a vessel to a ship that already exists; a vessel declared with a `spawn` binds itself once the server has built it. |
| `/voidcraftdev space vessels unbind <namespace:path>` | Removes a vessel's binding: `unbound <key>`, or `<key> was not bound`. The ship is untouched. |
| `/voidcraftdev space vessels status` | What the vessel spawner is doing (Issue #414, [ADR-0111](decisions/0111-production-vessel-spawning-from-content.md) D11). One summary line, `vessels: <n> declared with a spawn, <n> built this run, building <key|none>, ledger usable` (or `ledger UNUSABLE (<why>)`, in which case nothing is built), then a line per vessel, `  <key> r<revision> <WAITING\|BUILDING\|STANDING\|UNRESOLVED\|REMOVED> [<cause>] [ship#<n> at (<x>, <y>, <z>), <n> blocks now], template <n> blocks [DRIFTED]` (the position is where the ship is now, not where it was spawned, and the cause is one of D9's names), and a line `<key> r<n> UNDECLARED ship#<n>` for a ship whose declaration is gone. |
| `/voidcraftdev space vessels despawn <namespace:path> [<revision>]` | Deletes the ship that carries a spawned vessel's label, writes `REMOVED` to the ledger after the delete succeeds, and unbinds it. The revision is the declared one (or, for a vessel no longer declared, the newest the ledger holds) unless named: naming one is how the ship of a replaced declaration is removed. When the label finds **no** ship (it was destroyed) there is nothing to delete and the record is closed instead, which says so. Refuses, in one line, with `VESSEL_UNKNOWN` (the ledger has no live record at that revision: none, or already `REMOVED`), `VESSEL_BUILDING`, `VESSEL_NOT_RESOLVED` (the label finds several ships, or one Voidcraft has not discovered yet, or the engine declined to delete) or `VESSEL_OCCUPIED` (a player is aboard: `/vs delete` is the answer for a crewed ship). The declaration is untouched, so the next boot builds nothing; raise its `revision` to bring the vessel back. |
| `/voidcraftdev inspect helm <ship>` | Control token, the live stick, assists, and allocation outcome, then a `helm nav:` line: the throttle lever and the autopilot (Issue #283; see `1a nav:` below). |
| `/voidcraftdev inspect flight <ship>` | **The whole flight chain on one screen**, in the order a Forward press travels it: the live Helm stick, the demanded acceleration, the allocation outcome, the achieved wrench, the actuator frame P10 published, what the physics thread consumed and applied, whether Valkyrien Skies has the body pinned static or asleep, the body's own speed either side of the step, and what `kinematicsOf` answers. Reach for this first when a ship will not move. Line 9 is the body's **pose**: its world position, compass heading of the bow (0 = south), pitch and roll in degrees, linear velocity, angular velocity on the ship's own pitch/yaw/roll axes, and mass — so a test can tell a clean climb from a climb that is also pitching over. Line `1a nav:` (Issue #283) is the Helm's throttle lever, which scales line 1's stick before line 2 sees it, and the autopilot, which moves line 1's stick when nobody is pressing a key: `autopilot=GOTO/EN_ROUTE dest=(x,y,z) distance=… bearing=… eta=… braking=…m/s2 lastRelease=…`, or `autopilot=OFF lastRelease=MANUAL_INPUT` and the like, then `power=E4 S4 W4`: the Helm's power distribution in pips (ADR-0098; four each is balanced). Last comes `env=ATMOSPHERE` or `env=SPACE`: the flight environment, which the Helm takes from her dimension and the pilot never picks ([`helm-console.md`](helm-console.md), "Flying in space"). After it, `climbLimit=10.0m/s` is the most a held Up or Down climbs or sinks where she is: 10 m/s below the clear-air floor and in space, up to 200 m/s high above the build height (ADR-0170 Amendment 1, [`helm-console.md`](helm-console.md), "Weight support"). Line **4b** (ADR-0072) is the external wrench P10 folded into the frame on top of the actuators' achieved one — `4b external: tractor F=(x,y,z) T=(x,y,z)` while a tractor beam is pulling on this hull or on the hull it holds, `4b external: none` otherwise — including a hold on a hull at rest, whose spring pulls with exactly zero force — so line 5 is 4 + 4b on a healthy tick, and two ships joined by a working beam show equal and opposite 4b forces. |
| `/voidcraftdev gravity` | Issue #513 ([ADR-0079](decisions/0079-artificial-gravity-and-inertial-dampers.md) Amendment 1): how many held players' reports of their feet in a ship's frame were believed, refused (farther from the world position they sent than her motion over the lag allowance) or ignored (for a hold the server had withdrawn), how many holds the one-second grace kept through an unreadable frame or deck, every release by cause, and for each online player the ship whose field holds them, whether the hold is judged from a report or their world position, and their last release with its cause, feet, world position and her speed. A read. |
| `/voidcraftdev residency` | Issue #513 ([ADR-0030](decisions/0030-ship-shipyard-chunk-residency-keep-alive.md) third amendment): for each tracked ship, how many world chunks her physics residency tickets, the look-ahead they were given (three seconds unless her footprint would pass the 4,096-chunk cap) and how many times she has gone over the cap. Over the cap the look-ahead is shortened; the chunks under her are never given back. A read. |
| `/voidcraftdev dampers` | Issue #682 ([ADR-0079](decisions/0079-artificial-gravity-and-inertial-dampers.md) Amendment 4): how many pulses were put against a damper and how many some of which reached the crew, then for each loaded ship and gravity generator the acceleration its damper takes off the crew now, its headroom against its pulse capacity, the share of its demand served and its health. A read. |
| `/voidcraftdev inspect station <ship>` | Bound stations, seats, sessions, and leases. |
| `/voidcraftdev inspect tractor <ship>` | Every tractor emitter on one hull (ADR-0072): class, cell, beam axis, operating state, health, strength, heat and thermal alarm, trip, the mode waiting for P7, demanded and served watts, and the last fault by name with its tick, and the crew's tow length (`towLength=30.0m`, or `towLength=unset`); under each latched emitter, its link — target ship, latched cell, mode, hold and beam length, strain against its limit, the force cap, the force this tick and the wrench on each end, and any grace clock running. A TOW link adds `towTo=`, the length its tether is reeling to; a DOCK link adds `dock="<bay>" dist=… attitude=…deg speed=…m/s restAtDock=… DOCKED` (or `approaching`), which is where it leads its craft and how far she has come (ADR-0081). `held:` lines name every beam holding **this** hull, by mode and strain only. Capped (`cap=`, `truncated=`), permissioned, rate-limited and audited like `inspect lock` (`PermissionedTractorInspector`), because a link names its target. |
| `/voidcraftdev inspect sensors <ship>` | Every sensor array on one hull ([ADR-0192](decisions/0192-fire-control-array-structural-scanner-and-tacticals-sensor-mode.md)), one line each: `#<key> <type> <class> console=<science\|tactical> mode=<PASSIVE\|ACTIVE\|FOCUSED> heat=<heat>/<limit> power=<served>/<demand>W [shed=<reason>] state=<state> at <cell> facing <axis>`. `heat=unswept` means no sweep has resolved the array yet; `power=unserved` means the last allocation attached no load for it. Reads retained state only: it does not seed the sweep (`SensorArrayRuntime.peek`). The command to reach for when an array senses less than its row says: the mode, heat and power say which. Names no target, so it is not permissioned beyond the suite's own gate. |
| `/voidcraftdev inspect lock <ship>` | Every target lock the crew of that hull hold: state, cause, delivered quality, acquisition progress, the grace and retention clocks, the interference against it, and the ship each one is on. |
| `/voidcraftdev fire <ship> <mount> [<target>]` | Fires one launcher or weapon mount **through the station command pipeline a Tactical console uses**: opens a server-origin seat (`StationAccessMode.SERVER`, which waives only the proximity check a headless server cannot answer) at the lowest-numbered station on `<ship>` whose role may issue WEAPONS commands, takes its control lease, and submits the envelope. The bus drains it next tick through the shipped `LauncherFireHandler`/`WeaponFireHandler`, and the drain outcome is logged as `voidcraftdev station command: ... was APPLIED` or `... was REJECTED, <code>`. Aims along the mount's own `forward`; `<target>` is the ship a guided round is launched at (a guided launch without one is the launcher's `TARGET_UNAVAILABLE`). The mount's power, heat, ammunition, cooldown, and arc all still apply, and the hit is authorised by the server's damage claims — name the invoking actor (`actor:1` from the console) for the target in `<world>/voidcraft/damage-claims.txt` and run `/voidcraft protection reload`. Refuses by name: `MOUNT_NOT_FOUND`, `NOT_A_WEAPON`, `NO_FIRE_CONTROL_STATION` (place a `voidcraft:tactical_console`), and a lease another operator holds. [ADR-0055](decisions/0055-live-fire-server-seats-and-the-cascade-rig.md). **A flak cannon fired at a named `<target>`** (Issue #716) is aimed along the line from the cannon to that ship's centre, read from the Ship API; the cannon's arc still refuses a line outside it. |
| `/voidcraftdev barrage <ship> <mount> [<target>]` | Issue #716: a Capital flak cannon's **Barrage** (three real shells) through exactly the seat, lease and pipeline `fire` uses, as the Tactical console's CAPITAL BARRAGE key sends it (`voidcraft:weapon.request_barrage`). Aimed at `<target>`'s centre when named, along the cannon's facing otherwise. The weapon system refuses it as it refuses the console's: `BARRAGE_REQUIRES_CAPITAL_FLAK`, short of three shots of charge, heat, cooldown, `OUT_OF_ARC ... (barrage)`. Refuses `NOT_A_FLAK_CANNON` by name. |
| `/voidcraftdev aim <ship> <mount> <target>` | Issue #716, read only: where a flak cannon would aim at a ship. The range to the target's centre, the angle off the cannon's facing against its class arc and the Barrage's narrower one (`IN_ARC (Barrage too)`, `IN_ARC (not for a Barrage)`, `OUT_OF_ARC`), and the fuse it would set. Nothing fires. |
| `/voidcraftdev tractor <ship> <emitter> <hold\|pull\|push\|release\|tow\|dock> [boresight\|designated]` | Commands one tractor emitter **through the station command pipeline a Tactical console uses**, exactly as `fire` does: a server seat (`StationAccessMode.SERVER`) at the lowest-numbered station whose role may issue WEAPONS commands, its lease, and `TRACTOR_SET_MODE`, which the shipped `TractorModeHandler` decides on the next drain (logged as `voidcraftdev station command: voidcraft:tractor.set_mode ... was APPLIED`). `boresight` (the default) grabs the first foreign hull down the emitter's own axis; `designated` aims at the seat's own designation and guiding lock, which a headless server seat does not hold, so from the console it is refused `NO_DESIGNATION`. A mode to a latched emitter changes the mode only; retargeting needs `release`. Refuses by name: `EMITTER_NOT_FOUND`, `NOT_A_TRACTOR_EMITTER`, `NO_FIRE_CONTROL_STATION` (place a `voidcraft:tactical_console`). What the beam then did is in `inspect tractor` and `inspect flight`'s line 4b. See [`tractor-beams.md`](tractor-beams.md). |
| `/voidcraftdev tractor <ship> <emitter> strength <permille>` | Sets the emitter's strength, 100 to 1000 per mille, through the same seat and `TRACTOR_SET_STRENGTH`. Strength scales the force cap and the power the beam draws. |
| `/voidcraftdev tractor <ship> <emitter> length <metres>` | Sets the emitter's tow length through the same seat and `TRACTOR_SET_LENGTH` (ADR-0081 D2), in decimetres on the wire. The server clamps it to the class's 12 m standoff and its range (64, 96 or 160 m); `inspect tractor` shows the clamped `towLength=`. A TOW beam reels its tether to it at 2 m/s; a TOW started with none set keeps the length it latched at. `tow` keeps the target on a one-sided tether at that length, free to swing and turn behind the ship; `dock` leads the craft to this ship's dock point, which only a registered hangar bay provides today, and is refused `NO_DOCK_POINT` or `DOCK_UNFIT` by name otherwise. |
| `/voidcraftdev engage <ship> on\|off [hostile\|all\|pursue-<id>]` | Orders ENGAGE ALL (ADR-0087) on or off, as the Tactical console's key does but from no seat: the order is recorded and `EngageAllAutomation` acts on it on the next tick, seating two server seats (`StationAccessMode.SERVER`) at the ship's own Tactical and Helm consoles with their leases. `hostile` (the default) engages contacts her Tactical seat's sensors read `HOSTILE`; `all` (weapons free, what the Tactical console's key orders since ADR-0096) every classified contact that is not friendly, each spread over and locked at once (ADR-0106); `pursue-<id>` PURSUE & DESTROY that one ship (ADR-0106), ending `TARGET_DESTROYED` when it is gone. Refuses to start, by name in `inspect combat`, with no Helm or Tactical console (`NO_STATIONS`), a pilot who holds the flight token at any Helm console, or a crewed Tactical console (`STATION_CREWED`), or no weapon aboard (`NO_WEAPONS`). `off` stands it down as `DISENGAGED`. See "ENGAGE ALL from the console" below. |
| `/voidcraftdev inspect combat <ship>` | The automation on one hull: phase and rules, both seats and whether each still holds its lease, the doctrine (which face it holds on a target, what standoff, from her weapon mix), the target (contact, ship, range, sensor state, lock and quality, score terms), the autopilot it ordered and what the Helm reports, its fire and salvo presses and the last salvo answer, hostiles held and targets fought, and its last 12 decisions in words. When off, how its last engagement ended. Names its target's ship, and like the rest of the suite is gated by the flag and permission level 4; it has no separate per-principal audit boundary as `inspect lock` does. |
| `/voidcraftdev crew <ship> enlist <role[,role...]> [tool]` | Enlists a crew actor in ADR-0112's shared crew framework aboard one ship: one to eight roles (`helm`, `tactical`, `engineering`, `science`, `captain`, `damage_control`, `viewscreen`) and optionally a repair tool as `namespace:path` (`voidcraft:conduit_splicer`). The reply names the actor's key, `4700000000000000001` and up. The actor has no body. It acts only through a server seat at its ship's consoles (`StationAccessMode.SERVER`, which waives proximity and nothing else) or the repair gate a player's tool reaches, and it knows only what its own seats are told. Refused when the ship's crew is full (32). Every `crew` verb is scoped to the ship it names: an actor or task aboard another ship is answered as not found and left alone. |
| `/voidcraftdev crew <ship> dismiss\|suspend\|disconnect\|resume <actor>` | Dismisses an actor (their work goes back to the board, and their key is never reused), or suspends, disconnects or resumes them. Losing `ACTIVE` releases whatever they held. |
| `/voidcraftdev crew <ship> order throttle <0-100>` | Posts one Helm order to the ship's crew board under the source key `dev:helm-throttle`. Posting again with a different value updates that same task and bumps its revision; the same value is `UNCHANGED`. A Helm actor takes it, sits at the lowest-numbered Helm console, and submits `helm.set_throttle` through the station pipeline. The task completes only when the Helm's own handler applies it. While anybody but the crew — a player, ENGAGE ALL, a kept course — holds any of the ship's Helm consoles, no crew seat takes one, and a crew seat already at one yields the moment they sit down. |
| `/voidcraftdev crew <ship> cancel <task>` | Cancels one live task by its number (`task#N` in `inspect crew`); an action in flight is stood down and its late answer is stale. |
| `/voidcraftdev inspect crew <ship>` | The crew framework on one hull (ADR-0112 D9). It prints the header counts (actors, tasks by state, plans deferred, oldest open wait), then every actor with their roles, tools, state, the task they hold, the action awaiting an answer or why they are idle, then every task with its key, role, state, score, due tick, holder, revision and last outcome, then the ended tasks, then the decision journal. Each list is capped and says how many it left out. It reads and changes nothing. See "Crew work" below. |
| `/voidcraftdev door <ship> <door> <open\|close\|automatic>` | Commands one pressure or blast door through the Damage Control pipeline from the same kind of server seat; the shipped `AtmosphereDoorHandler` decides it. Refuses `NO_DAMAGE_CONTROL_STATION` on a ship with no Damage Control console. |
| `/voidcraftdev helm <ship> <maneuver>` | Takes the Helm stick with a server-origin grant and holds one full-deflection maneuver: `forward`, `back`, `up`, `down`, `port`, `starboard`, `yawleft`, `yawright`, `pitchup`, `pitchdown`, `rollleft`, `rollright`, `stop`, `estop`, and `idle`. Every one but `idle` arms the hover assist exactly as the console's keys do (weight support: see [`helm-console.md`](helm-console.md)); `idle` releases the stick with support off, so a flying hull falls. The stick is held until another maneuver replaces it, exactly as a console key's is. **This bypasses the station lease a console would hold, and nothing else** — the token, sequence, and rate checks, `FlightController`, `ControlAllocator`, and P10 are all the production ones, and nothing here writes a velocity, a throttle, or a wrench. It exists because a dedicated server driven from its own terminal has no player to stand at a console, so without it there is no way to fly a ship headlessly; `scripts/helm-flight-smoke.sh` is its consumer. A grant takes the stick from whoever held it, which the reply says out loud. |
| `/voidcraftdev helm <ship> throttle <0-100>` | Sets the Helm's throttle lever (Issue #283, [ADR-0077](decisions/0077-helm-throttle-autopilot-and-navigation-target.md)) with the same server-origin grant as `helm <ship> <maneuver>`, bypassing the station lease and nothing else. The lever scales every maneuver's stick and never weight support; see [`helm-console.md`](helm-console.md) ("Throttle"). |
| `/voidcraftdev helm <ship> vertical <full\|fine>` | Sets how hover flies Up and Down ([ADR-0064](decisions/0064-lift-engines-and-weight-support.md) Amendment 1) with the same server-origin grant: `full` climbs on her whole lift (less a reserve for attitude) and brakes with gravity and her downward thrust, `fine` (every Helm's default; the Endeavours fit out `full`) is the steady 10 m/s hover for landing, as the Helm's Fine Hover key sets it. `inspect flight`'s `1a nav:` line reads `vertical=FULL\|FINE`. |
| `/voidcraftdev helm <ship> power <engines\|shields\|weapons> <2-8>` and `power balance` | Moves the Helm's power distribution (ADR-0098) with the same server-origin grant as `helm <ship> <maneuver>`, bypassing the station lease; when someone else holds the Helm token it takes it, which clears that holder's stick and releases their autopilot, and the reply says so: the family goes to that many of the twelve pips and the other two rebalance, or all three go back to four. The reply names the distribution now in force and each family's factor (pips over four). Shields recharge and energy weapons charge by that factor; engines draw and deliver by it, above balanced for every actuator and below it for every actuator but a lift engine, and below balanced the stick is scaled too; `inspect flight` line `1a nav:` ends `power=E4 S4 W4`. A shield face that is full and a weapon whose capacitor is full ask for nothing, so their pips show only while they refill. |
| `/voidcraftdev helm <ship> autopilot <off\|hold\|cruise\|goto <x> <y> <z>\|approach\|follow>` | Engages or releases the Helm's autopilot with the same grant. `goto` takes a **world** waypoint and stops within 3 m and 0.5 m/s; `hold` holds where she is; `cruise` keeps going ahead on her heading, level at her height (ADR-0091). `approach` and `follow` need a navigation target, and a server grant has no seat or sensor picture of its own, so they use the target a crew member seated at this ship's Helm console has selected with NEXT CONTACT, at the default 60 m stand-off — and are refused (`no Helm seat aboard … has a navigable contact selected`) when nobody has. The autopilot moves the stick through `FlightController`, the allocator and P10 exactly as a console order does, and any maneuver (including `helm <ship> stop`) releases it; `inspect flight` line `1a nav:` says what it is doing. Players use `/helm goto` and `/helm autopilot` from a Helm console instead, which is not a developer command and needs the console's lease (see [`helm-console.md`](helm-console.md)). |
| `/voidcraftdev airlock cycle <ship> <controller> <interior\|exterior>` | Asks one airlock controller to cycle toward one of its two sides. Unlike `helm`, which bypasses only the lease, this **calls the subsystem directly and so skips the whole station pipeline** — authentication, the submission budget, the replay watermark, payload shape, the lifecycle fence, the Damage Control domain, the control lease, the station context, the exterior-access entitlement, and the ADR-0018 audit. Everything below that boundary is the production path: the interlock, the pump's watts, the conserved gas transfer, and the revision-fenced commit. It exists because a headless server has no player to stand at a console block, and it is why the suite needs `-Dvoidcraft.devCommands=true` plus permission level 4. |
| `/voidcraftdev airlock override <ship> <door>` | Hand-cranks one door past its pressure interlock, with the same direct call and the same list of things it skips. It needs no watts, which is the whole point of it — the ship it exists for is the one whose reactor is out. On a pressurised hull this really does vent the compartment behind the door; that is what an override is. |
| `/voidcraftdev power breaker <ship> <component> <true\|false>` | Opens/closes a breaker (`PowerCommands#setBreaker`, `SERVER` origin). |
| `/voidcraftdev power priority <ship> <component> <CRITICAL\|HIGH\|NORMAL\|LOW\|SHED>` | Changes a consumer's load-shedding priority. |
| `/voidcraftdev reactor scram <ship> <reactor>` | Emergency shutdown. |
| `/voidcraftdev reactor shutdown <ship> <reactor>` | Orderly shutdown. |
| `/voidcraftdev reactor restart <ship> <reactor>` | Restart sequence. |
| `/voidcraftdev reactor flushcoolant <ship> <reactor>` | Coolant flush. |
| `/voidcraftdev reactor settarget <ship> <reactor> <watts>` | Commands an output target. |
| `/voidcraftdev reactor injectcoolingdamage <ship> <reactor> <permille 0-1000>` | The documented SERVER-only cooling-damage fault-injection surface. |
| `/voidcraftdev damage inject <ship> <x> <y> <z> <energy>` | Queues one server-origin internal-secondary impact at a named **world-space** point for the next P7/P8 resolve and commit. It is for reproducing a local component fault behind a live shield field — e.g. a powered viewscreen camera's real `DEGRADED` state — and intentionally accepts neither component identity nor health. It carries the fixed `actor:1` developer-automation provenance, so a server owner must explicitly authorize `actor:1` for the target ship in `voidcraft/damage-claims.txt`; a missing or denied claim still refuses the hit. A current P3 damage frame must be bound, so wait one tick after spawning or structural edits if it says none is available. |
| `/voidcraftdev shield hit <ship> <x> <y> <z> [energy] [frequency]` | Classifies a synthetic world-space impact (`ShieldHitCause.FIXTURE`), then resolves the Issue #22 energy outcome against that region's real charge — draining it, possibly collapsing it, and emitting the committed impact the client renderer draws. The reply ends `charge=<left>/<capacity> emitters=<n>`: the face as the hit left it, before a recharge a moment later can refill it. |
| `/voidcraftdev shield show [<weapon>\|all] [<energy 0-1>] [<ship>]` | Shows each weapon's shield hit so its look can be judged without a fight: on the ship whose hull is nearest you (or the one named), on the side facing you (picked again for each weapon), about 4 s apart, `beam`, `phaser`, `spinal`, `torpedo`, `missile`, `nullstar`, `flak`, `collision`, then the shield's `fall` (collapse) and its `return` (recovery). One weapon shows only that one; `fall` is always followed by `return`. Beam, phaser and collision are held (a hit every 5 ticks for 1.4 s at one spot), flak is five pellets with their pepper. Default energies: beam .55, phaser .55, spinal .95, torpedo .8, missile .55, nullstar 1, flak .2, collision .7; a given energy replaces them all. Your action bar names the weapon shown. **A picture only**: the very packets a real hit sends, to the players it reaches, and nothing on the server changes — no damage, shield charge, power or shield state. A second show on a ship replaces the first, a ship that goes away ends hers, a server stop ends all. The schedule is `voidcraft-application`'s `ShieldShow`; the runner is `bootstrap/shield/ShieldShowRunner`. |
| `/voidcraftdev shield show stop [<ship>]` | Ends the show on that ship, or every show; a fall already shown gets its return at once, so no shield is left drawn dark. |
| `/voidcraftdev propulsion setpowerfraction <ship> <actuator> <fraction 0-1>` | Overrides committed actuator power availability — "the server-side override a test or admin uses to starve or restore an actuator". **The override lasts until the next P5 solve**, which is one tick: `PowerAllocationSystem` owns this field and rewrites it from the watts the actuator's network served. To starve a thruster for longer than a tick, cut its supply — `power breaker ... false` — rather than writing the field. |
| `/voidcraftdev scenario list` | Lists the one-command combat scenarios. See [`docs/quick-combat-scenarios.md`](quick-combat-scenarios.md). |
| `/voidcraftdev scenario <name>` | Starts one (`dogfight`, `ambush`, `damage-control`, `shield-stress`, `sandbox`, `fleet`, `solo`) beside the invoking player: surveys an empty arena, builds and fits the ships, seats scripted crews at their consoles through `StationGateway` (`StationAccessMode.SERVER`), switches the player to Creative where they stand, and fights the engagement to an outcome read from committed state. Refuses, with the reason, when no candidate arena is safe or another scenario holds the battlefield. [ADR-0058](decisions/0058-one-command-combat-scenarios.md). |
| `/voidcraftdev scenario warp [<ships>] [watch]` | Short form: `/voidcraftdev warp 7 [watch]` ([Warp](#warp-warp-ship-jump)). The group warp: its title and words say GROUP WARP, a chase's say CHASE. Builds the Endeavour in the space dimension, confirms a route to another star and charges her warp drive. `warp` puts you on her bridge and she goes by herself; `warp watch` puts you about 100 m off her side, she goes by herself, and you are taken to where she arrives. One start is one jump: after she arrives, or the warp is called off, or her drive refuses one order ten times, she is left to you and chat says how to go again. `scenario stop` takes her away and puts you back. See [`docs/warp.md`](warp.md). A number from 1 to 7 (`scenario warp 5`, `warp watch 5` or `warp 5 watch`) is how many ships go together, yours included; no number is one, as before, and 0 or 8 and over are refused with nothing built. The others are more Endeavours (Endeavour B to G), built one after another ahead of yours in an arrowhead that opens forward, laid out along the lane so it holds once each has turned onto it: the i-th other is 90 m a rank to the side (odd left, even right), 60 m a rank ahead, 12 m up in ranks 1 and 3 and down in rank 2 (`WarpFormation`). They charge together; none engages until every one that can still go is READY, then all engage on the same tick. One whose drive gives up or is called off no longer holds the rest, and one still not ready half a minute after the first was is stood down; chat names it and why, in one set of lines for the group. A ship sent ahead by hand (her own Engineering console, `/warp engage`) is not waited for or stood down: chat says she went ahead, and the others still go together. They go as one group, in one corridor place and each on her beat, and come out in the same shape 1.7 times wider ([`docs/warp.md`](warp.md), "Several ships go as one"). With `watch` the eye stands back on the lane until every ship is in a 70 degree view, leaving and arriving. `scenario stop`, a failed build and a player leaving take every ship away. Valkyrien Skies only sends a client the ships within its `shipLoadDistance` (128 m by default), so the ranks beyond the first are not drawn from her bridge unless it is raised (the farthest of 7 is about 325 m from her). The watcher's eye stands farther off: with 7 ships the farthest is about 545 m from it as they leave and about 640 m as they arrive, so `watch 7` needs `shipLoadDistance` raised to about 640 for every ship to be drawn. |
| `/voidcraftdev scenario transwarp [<ships>] [watch]` | The same by transwarp: a hole in space opens ahead of her and she goes through a tunnel. |
| `/voidcraftdev scenario galaxy-crossing`, `galaxy-crossing-full` | [ADR-0194](decisions/0194-the-second-galaxy.md)'s crossing to Andromeda: the Endeavour is built in space off Vael as `scenario warp` builds her off Sol, the lane `voidcraft:lane/vael-ilith` and Ilith are charted for her (`nav chart`), her route to Ilith is confirmed and her Transwarp field charges; she goes once, by herself, and is yours at Ilith. `galaxy-crossing` shortens her charge and transit to a tenth for looking only (`warp <ship> trip 10`: about 25 s of charge and a minute of transit); `galaxy-crossing-full` is the real length (about 4 minutes of charge and 10 of transit). `scenario stop` takes her away and puts you back. See [`docs/warp.md`](warp.md) ("The second galaxy") |
| `/voidcraftdev scenario riptide [<ships>] [watch]` | The same by Riptide: light wraps her hull and she dives through space as if it were water. |
| `/voidcraftdev scenario chase [1-5]` | [ADR-0187](decisions/0187-slipstream-chase.md)'s slipstream chase, told as the Movie tells it, which runs by itself; its title says CHASE. In open space the Kestrel, a Resolution, goes to warp for Alpha Centauri at factor 1 and is in warp for 8 s before 1 to 5 chasers (1 by default) go after her together at a higher factor. All of that is set up before you are brought aboard: you wait where you stood and are told "Setting up: ...", and are brought aboard when she is in warp and every chaser is charged, confirmed and turned; you go 5 s later, and are told who you are, whom you chase and that = shows it as the Movie does. The log's `CHASE-STAGE` lines give the timing in run ticks. Each chaser carries a capital warp scanner in place of her own and orders SLIPSTREAM on the Kestrel's field, on the sides behind, above, below, behind, behind (berths 0 to 4). You are on the bridge of the first chaser. Every chaser flies a warp of her own, in no group. The chase is told from 17 s before the tear, and they break in one after another, each on her beat, and take their berths beside her. 45 s after the last is in, the Kestrel drops out of warp and all come out beside her; the scenario is over then and does not start over (its ships stay until `scenario stop`). Chat tells each beat in the Movie's words, a chaser whose scanner never read her (she stays behind) and a chase that failed and why. A chase in which nobody breaks in tells each chaser why and ends FAILED, not COMPLETED; with a `seconds_per_light_year` too low for her warp to be broken into (under 2.9, or 4.3 by Transwarp; the default is 30) it is refused at once with the setting that would do. `cast chaser_2=...` flies two chasers, and so on. A player's bare command opens the cast picker: `quarry` and `chaser_1` to `chaser_5`, each an Endeavour or a Resolution |
| `/voidcraftdev scenario chase-quarry [1-5]` | The same from the Kestrel's bridge: you are brought aboard when she and the chasers are charged, she goes to warp 5 s later, you are told the ships closing in, and see and feel her wall give from inside |
| `/voidcraftdev scenario chase-fly [seconds]` (also `transwarp-chase-fly`, `riptide-chase-fly`) | You fly the chase. The number is the pace both ships fly at, seconds a light-year (1 to 600); with none 16 by Transwarp and 7 by Riptide (a slow player needs 13.9 and 6.1 there: their drives charge longer) and 5 by Warp, whatever the server's `seconds_per_light_year`, and one too fast is refused with the least that fits. It is set only on the chase's two ships (log `WARP-PACE`) and put back when the run ends. You are brought to the Helm a second after the Kestrel is in warp; you have the Endeavour's Helm, whose supercapital scanner reads her wake, and give every order yourself on the Helm's chase page (factor, SLIPSTREAM, side). The crew sees to your readiness (the drive's way and the confirm), the screen shows the one next step with the seconds left, and when you have given no order 15 s after you are at the Helm your crew takes the chase and says so; any order of yours wins (ADR-0187 D20). Your warp has to be faster than hers: when you are half way to her she goes one factor faster, once, if you can still catch her after it. Catch her and you break into her bubble and ride with her 45 s; let her outrun you and she gets away. Either way the scenario says so and is over. Once you are through her wall (8 s after the tear) the Helm is yours inside her bubble (ADR-0187 D6): fly and fight beside her (close the warp view to fly), but keep within 1,500 m of her middle, or you drop out of warp alone and the scenario is over. Cast roles `quarry` and `chaser` |
| `/voidcraftdev scenario transwarp-chase [1-5]`, `riptide-chase [1-5]` (and their `-quarry` and `-fly` forms) | The same chases by Transwarp or Riptide: every ship goes that way, and the beats between break-ins are 0.8 times (Transwarp) or 1.2 times (Riptide) the Warp ones. A Riptide field is read from half as far, which the ships' spacing (under 1 km) allows |
| `/voidcraftdev scenario <name> <count>` | The same with the scenario's own size: `scenario fleet 3` fights three corvettes. Only a scenario that takes a size accepts one (`fleet`: 1 to 8, default 5); any other refuses the number. [ADR-0063 D11](decisions/0063-shield-balance-impact-localization-and-combat-presentation.md). |
| `/voidcraftdev scenario <name> <x> <y> <z> [<count>]` | The same from the server console, staged beside the named position; nobody is moved. |
| `/voidcraftdev scenario <name> ship <id> [<count> \| <x> <y> <z> [<count>]]` | Names the ship the player commands and skips the ship picker that `sandbox` and `fleet` open for a player who names none; an id the scenario does not offer is refused with the list. Scripts and harnesses use this form (`scenario sandbox ship endeavour`). [ADR-0074](decisions/0074-scenario-ship-picker.md). |
| `/voidcraftdev scenario <name> cast [<role>=<ship> ...] [at <x> <y> <z>]` | Names which ship plays each part of `tow`, `capture` or `dogfight` and skips the cast picker those open for a player who names none; a part left out is its default, so a bare `cast` is the scenario as written. Tab completes each part's ships; an unknown part or ship is refused with the list; the console must give `at`. The start's reply and `scenario status` print a `Cast:` line. Scripts and harnesses use `cast` (`scenario tow cast`). [ADR-0138](decisions/0138-scenario-casts.md). |
| `/voidcraftdev scenario status` | The running scenario's name, run number, lifecycle, elapsed ticks, arena, ships, each crew seat and whether it holds its lease, the step it is waiting on with its watchdog, the outcome or failure, the last eight beats, and the controller's and server's tick cost. |
| `/voidcraftdev scenario stop` | Cancels the scenario if it is still running and gives back everything it took, newest first: seats, scoped damage claims, damage watches, the observer's game mode, ships, pads and force-loads. Reports any release that failed. |
| `/voidcraftdev scenario swivel`, `swivel swap` | [ADR-0197](decisions/0197-a-prototype-swivel-engine.md)'s prototype: an Endeavour with ten engines whose nozzles turn, beside an ordinary one, in open space. You are seated in the prototype; `swap` moves you to the other and back. Nobody fires. `scenario stop` takes both away and puts you back. See [`docs/quick-combat-scenarios.md`](quick-combat-scenarios.md) ("Swivel") |
| `/voidcraftdev scenario hangar` | Builds the *Tender*, a hangar carrier with a docked shuttle and a docked escape pod, on packed-ice aprons, and registers her two bays. Nothing fires and nobody is seated; the bays are yours. See [`docs/hangars-and-shuttles.md`](hangars-and-shuttles.md) and [ADR-0076](decisions/0076-hangars-shuttles-and-escape-pods.md). |
| `/voidcraftdev hangar status` | Every registered hangar bay: its number, name, carrier, state (`DOCKED`, `LAUNCHING`, `OUT`, `RECOVERING`), door, craft and the actions it offers. |
| `/voidcraftdev hangar launch\|board\|recover\|pod <bay>` | One hangar action at a bay, as its console would ask it, with the command's permission standing in for the console's reach; every other check (carrier state, bay state, speed, door, launch site, recovery preconditions) is the hangar service's. `board` launches and then moves the player who typed it to the shuttle's cockpit, so it refuses from the server console. A refusal names its `HangarFault`. |
| `/voidcraftdev timescale` | Prints the developer simulation timescale, e.g. `Voidcraft simulation timescale: 0.25x`, and, below 1.0, how many server ticks each Voidcraft step takes. See "Slow motion" below and [ADR-0059](decisions/0059-developer-simulation-timescale.md). |
| `/voidcraftdev timescale <scale>` | Runs Voidcraft's whole P0–P10 pipeline on only a fraction of server ticks: `0.1` to `1.0`, at most three decimal places (`0.25` = every fourth tick). Takes effect on the next server tick. Values above 1.0, below 0.1, or with more decimals are refused with the reason. Not persisted: every server start is 1.0. |
| `/voidcraftdev timescale reset` | Back to `1.0x`; the same as `timescale 1`. No restart needed. |
| `/voidcraftdev stall <ms>` | Holds the server thread asleep for 1 to 30,000 ms, as a chunk-generation burst, an autosave or a collection would, while Valkyrien Skies' physics thread (not synchronized to the game thread in its default configuration) keeps stepping every ship. Issue #599's lag probe: `scripts/ship-launch-repro.sh` (`LAUNCH_MODE=stall`) uses it to stall the server at a chosen moment of a flight. Logs a WARN with the time it held. See "Ships launched by a stalled server" below and [ADR-0167](decisions/0167-actuator-frames-expire-on-a-stalled-server.md). |
| `/voidcraftdev smoke run <ship>` | Installs a fixture if one is not already present, then runs ~13 checks across every subsystem and reports `[PASS]`/`[FAIL]` per check plus a summary. Three of them read state the live tick loop produces — the served power fraction, the intact trunk, and the feasible actuator set — so run it a tick or two after the fixture exists, exactly as the `networks=1` check has always needed. The run scrams the reactor and then restarts it, so it leaves the rig recovering rather than dead; the restart countdown means the ship is unpowered for a couple of seconds afterwards. |
| `/voidcraftdev lint <ship> [ship-class]` | Reads published ship state and reports shipyard function checks as `[PASS]`, `[WARN]`, or `[FAIL]`, followed by a `LINT_JSON` line. Optional class is `ship-patrol`, `ship-capital`, or `ship-mega` from ADR-0003. It does not change the ship. |

### Shipyard lint

Run `/voidcraftdev lint <ship>` after the relevant topology and one normal tick have published.
The command uses the same `-Dvoidcraft.devCommands=true` and permission-level-4 gate as every
other developer command. Its report exposes power layout and structural weak points, so it must
never be sent through an ordinary player-facing inspection path. `here` or a numeric ship id works
as with `inspect`. Pass an optional ADR-0003 class name to compare its measured counts with the
canonical benchmark fixture. Lint does not install a fixture, issue a command, or mutate state.

Each line has a stable code and, where a specific component or room is responsible, a ship-local
block coordinate. `PASS` means that check held on the current published snapshot. `FAIL` names
an observed functional defect. `WARN` marks a limitation or a concern requiring inspection:
no furnished interior on the existing `fixture install` rig makes airlock and walking checks
inapplicable; the ADR-0003 `ship-patrol` target has one reactor, so a reactor distribution rule
cannot be proved on that class. The installed developer rig is a translation harness with no
pitch torque on a plate whose centre of mass sits at a cell centre; its missing rotation is
reported as `WARN` only while every actuator belongs to the fixture ledger. A physically built
ship with the same gap receives `FAIL`. Dirty or unavailable published state and an exceeded work
budget also produce `WARN`; the JSON `complete` field is then `false`. A clean result requires zero
failures and `complete=true`.

| Check | What a failure means |
|---|---|
| Power | A consumer has no generator path or cannot receive its declared watts even at top priority; an isolated node or absent usable storage is also reported. Rated cut-link limits are queried through the production allocator. Simultaneous overcommit is a warning because priority shedding may be intentional. |
| Propulsion | A translation or rotation probe cannot be allocated, or removing one actuator loses an otherwise available maneuver. A powered trunk must be adjacent to each nozzle. Partial-authority warnings report requested and achieved axial force or torque, residual wrench magnitudes, and solver sweeps. |
| Atmosphere | A built room is breached, lacks life support, or has no door path to another room; a built interior also needs an airlock route to vacuum. |
| Shields | Every face needs an associated, power-fed emitter, and no face should be starved relative to the others. |
| Damage survivability | All critical units of one type sharing one room, or all critical units on or beside a solid outer extent face, creates one-hit failure risk. A critical unit outside the published extent fails at its own cell. A single reactor cannot prove room diversity and receives `WARN`. At most 256 ship-local point samples, no farther than two cells from critical units, can prove that at least one unit is behind solid or published interior cells. Unclassified air, unavailable samples, and the probe cap return `WARN`/incomplete. |
| Station access | A console must have a walking path from a published airlock through the room-door graph. |
| Launcher classes | Issue #271: a magazine feeds only a launcher of its own class. `launcher.magazine_class_mismatch` (`WARN`) is a magazine wired to a launcher of another class, which only the fixture rig can do; `launcher.magazine_class_unmatched` (`WARN`) is a magazine with no launcher of its class aboard while launchers of another class are. Both name the magazine's cell. A hull whose magazines all match its launchers, which includes every standard-only hull, reports nothing here. See [`component-classes.md`](component-classes.md). |
| ADR-0003 class | Compares blocks, components, compartments, and each defined system kind. Missing exact runtime measurements, or measurements from dirty or ownership-invalid topology, are `WARN` rather than invented or stale counts. |

ADR-0003 names three kinds that the current runtime cannot count exactly:
`thruster-group` has actuators but no canonical group identity, `coolant-loop` has reactor
coolant quantities but no loop identity, and `bulkhead-controller` has door/airlock state
but no controller identity. Lint emits a separate `WARN` for each unavailable count and
keeps the report incomplete. [Issue #245](https://github.com/CrazyMan28/voidcraft-prime/issues/245)
owns the runtime identity contracts and their eventual exact conformance comparisons;
Issue #138's no-new-state rule forbids inferring these counts.

The final `LINT_JSON` line is a single JSON object with `schemaVersion`, `ship`, optional
`fixtureClass`, `elapsedNanos`, `complete`, and ordered `findings`. Each finding has `severity`,
`code`, `message`, and a nullable ship-local `cell` (`x`, `y`, `z`). Build scripts can parse that
line without scraping the chat text. `elapsedNanos` reports the on-demand pass duration; a
budget warning indicates that a bounded check was not completed during this pass.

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
- twelve `thruster/maneuvering` actuators as three axis-aligned banks of two mirrored pairs each —
  the axial (z) bank answers Forward and Back, the vertical (y) bank answers Up and Down, the
  lateral (x) bank answers Port and Starboard — so every translation Helm can ask for has an
  actuator that can push it, and yaw is answered by the axial bank's two columns throttled against
  each other. Each pair's members occupy the two columns whose cell centres straddle the centre of
  mass on the two axes that pair's own torque depends on, so both torque terms a bank's thrust can
  produce cancel exactly, for any hull whose centre of mass falls on the half-cell grid (every
  uniform hull whatever its thickness); to within a quarter of a cell per axis otherwise. A Helm
  intent on any of the six translation axes produces thrust on that axis rather than a spin.

  **Each thruster is rated from the hull's own mass, not from a constant**, and this is the second
  thing about the rig that had to be measured rather than guessed. It was a flat 10 kN a thruster
  whatever it was bolted to, so the 7×7 plate's forward pair answered a full-deflection Forward
  with 20 kN — a real, correctly-directed, permanently `SATURATED` 0.16 m/s² on 122 500 kg. That is
  not enough to move anything: the same hull's static friction against the ground is about 735 kN
  (Valkyrien Skies rates stone at 2 500 kg a block with μ = 0.6, under gravity of 10 m/s²), and
  [ADR-0011](decisions/0011-force-torque-cadence-and-backend-policy.md)'s live run had already
  recorded "horizontal force into a landed hull produced no measurable Δv (collision friction)" at
  ten times that acceleration. So the Helm reported control held, four feasible actuators, no
  `POWER_STARVED`, and a velocity of exactly `0.0 m/s`, for ever, with nothing anywhere reporting a
  fault — because nothing had faulted.

  A thruster is now rated to carry its share of the most the flight surface can ever ask of *this*
  hull on the axis it answers: `mass × AssistGains.STANDARD.stickLinearMetresPerSecondSquared() /
  2`, the divisor being the two thrusters that answer any one direction. On the plate that is
  1.225 MN a thruster and 2.45 MN of forward bank against 1.225 MN of hull weight — a
  thrust-to-weight of 2.0, and more than three times the friction threshold — and the same 2.45 MN
  is what the vertical bank puts against gravity and the lateral bank against nothing at all, since
  nothing on a landed hull resists sideways thrust the way the ground resists lifting off it. The
  install summary names both the mass it read and the rating it derived. It is rated to exactly the
  ask and no more, because a rig carrying headroom would be claiming a capability the pilot has no
  way to command;

  **Every pair is a straddle around the centre of mass, not a placement that happens to cancel.**
  The axial bank's two pairs sit in the same columns, differing only along z — a z arm produces no
  torque against a z force, so both pairs have identical x and y arms, their columns are mirror
  images, and the least-squares optimum is the symmetric one for *any* demand. An earlier layout
  shifted the aft pair a column outward when a hull needed two thruster rows, which kept each pair
  self-cancelling but gave the aft pair a ±1.5 m yaw lever against the forward pair's ±0.5 m. Those
  columns are ill-conditioned enough that `AllocationSettings.STANDARD_MAX_SWEEPS` does not converge
  them, and only a demand large enough to pin both thrusters at the allocator's clamp hid it: a
  half-deflection stick left 29.4 kN·m of parasitic pitch and an `INFEASIBLE` outcome the force did
  not deserve, and breaking one block off the hull after install was enough to do it at full
  deflection too. Same-column members leave 0.0006 N·m.

  The vertical and lateral banks hit the same failure mode from a different direction while Issue
  #12 added them: a near member's z (or y) offset from the trunk was a fixed cell count from an
  *integer* trunk coordinate, not from the *continuous* centre of mass, so on a hull whose centre of
  mass lands on a cell boundary the two sides of a pair measured out to different arm lengths — 2.5 m
  one way, 1.5 m the other — even though each pair still cancelled its own torque exactly. The longer
  arm needed a visibly larger throttle spread to cancel its own (correspondingly larger) torque, and
  coordinate descent solved that measurably slower: `SATURATED` with real residual where the
  short-armed pair converged to `ACHIEVED` in two sweeps every time. The fix both banks now share is
  to derive the second side of every pair from the first with `Anchor#pairedLayer`, which mirrors
  about the true centre of mass rather than the trunk's own cell, so a pair's two arms are equal by
  construction on every hull rather than only on the ones where the centre of mass happens to land on
  a half-cell. A review caught the axial case and this one, which is why this section keeps the
  count of prior corrections rather than resetting it at each redesign;
- **the rig has thrust on all six translation axes**, twelve thrusters answering Forward, Back, Up,
  Down, Port, and Starboard two apiece, plus the yaw the axial bank's own two columns can throttle
  against each other. Widening the old four-thruster rig to this was not free: the trunk's ADR-0017
  rating and the reactor class's cooling now cap the rig at several hundred watts of declared
  generation (hull-dependent — the install summary and `inspect power` name the real numbers for the
  hull in front of you) against the steady load twelve actuators draw, not the four the original
  sizing note priced. `DevFixtureRig.totalConduitCountFor` reports the exact trunk-plus-riser conduit
  count for the ship as it stands, since the vertical and lateral banks' riser runs are
  hull-dependent rather than fixed the way the trunk itself is;
- six `shield/emitter` components, one associated with each of the six `ShieldRegion`s, each
  directly above a trunk node so it too is fed by the network;
- **Issue #26's ordnance**: one `launcher/mount` (a torpedo tube, `LauncherTuning.torpedoTubeDefaults()`,
  chambered for `MunitionKind.TORPEDO`), the `launcher/magazine` that feeds it (`MagazineTuning
  .torpedoMagazineDefaults()`, loaded to capacity), and one `pointdefense/mount` (`PointDefenseState
  .initial()`, mode `AUTO`) — registered above the two bridge stations so `inspect component` has a
  real, correctly typed instance of each new component type to show, with a real diagnostic summary
  line (`launcher:kind=TORPEDO heat=0 cooldown=0`, `magazine:kind=TORPEDO rounds=4 reload=0
  feeds=component#N`, `pointdefense:heat=0 cooldown=0 mode=AUTO`). **These three are deliberately not
  face-adjacent to the power trunk or any other conducting node.** `LauncherTuning.launchPowerWatts`
  is a continuous ready-to-fire demand and `PointDefenseTuning.engagementPowerWatts` an
  engagement-transient one, and `PowerAllocationSystem` serves both at `HIGH` priority (Tasks 11/13
  of Issue #26) — the same band the rig's own thrusters compete in. Attaching them for real would
  mean re-deriving the rig's carrying-rating and cooling-rate sizing (see "The rig is sized against
  the live balance constants" above) for a fourth and fifth kind of load, which is a rebalance of an
  already shipped rig, not what this fixture extension is for. So `inspect component` reports these
  three at `power=0.00`, isolated, on purpose. Since Issue #239 that makes the rig's tube unable to
  launch: `fire` on it is refused `INSUFFICIENT_RESOURCE` (`NO POWER` on the fire-result channel), because
  a tube launches only once an allocation has served it its launch power. A hull meant to launch is built
  with a reactor core beside its tube, as `scripts/torpedo-cascade-smoke.sh`'s attacker plate is.
  `/voidcraftdev fire` (Issue #107) fires a placed or installed launcher through the station pipeline; there is still no live-intercept verb — see `verification/issue-26-guided-weapons-point-defense/README.md` for exactly what that
  leaves proven at this tier versus what the integration-test tier (`LauncherFireIntegrationTest`,
  `GuidedProjectileIntegrationTest`, `PointDefenseIntegrationTest`) already proves against the real
  domain systems;
- **ADR-0072's tractor emitter**: one standard `tractor/emitter` on the emitter row's fourth
  column, directly above the trunk's far conduit, so unlike the ordnance it *is* a real attached
  load — served at `NORMAL` priority beside the shield emitters, and drawing nothing until a
  `tractor` command engages it. The install summary names it as `tractor=component#N`. The rig binds
  no Tactical station, so `tractor` on a fixture hull needs a placed `voidcraft:tactical_console`
  first, exactly as `fire` does;
- a shield field box already fitted to the ship's real block extent (`ShieldFieldGeometry.fittedTo`,
  a 1.5 m standoff beyond the hull), because `ShieldSystem` fits every ship's bank to its own hull
  automatically as soon as both exist (Issue #109) — the default `ShieldFieldGeometry.standard()`
  box sits about model coordinate `(0, 0, 0)` and Valkyrien Skies places shipyard coordinates far
  from that origin, so without a fit, hits would classify against a box the hull is nowhere near;
  the install summary's `field=` entry reports whatever the bank already carries rather than fitting
  it again;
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

## Target locks (`inspect lock`)

`/voidcraftdev inspect lock <ship>` is the one reader in the game that names which ship a lock is
on, which is why it goes through `PermissionedLockInspector` rather than reading the registry: the
capability is checked before any rate state is allocated and before any lookup, every admitted read
costs an entry in a bounded audit ring, and a hull whose crew hold no locks is an empty answer
rather than a refusal, so a refusal is always a fact about the caller and never about the ship.

The developer suite holds the capability outright and supplies a fixed `server-console` principal,
because the suite is already behind `-Dvoidcraft.devCommands=true` plus permission level 4 and the
gateway carries no per-caller identity. The consequence is worth knowing when reading the trail: it
records that the console looked, not which operator was sitting at it.

Reading a row: `state` and `cause` together answer "why is fire control not holding this". A lock
that keeps reaching `DEGRADED` with cause `INTERFERENCE` is being jammed; one reaching `BROKEN` with
`SIGNAL_LOST` has lost the contact itself; one reaching `BROKEN` with `UNDESIGNATED` was deliberately
let go by its own seat rather than lost; one that never leaves `ACQUIRING` is being fed a solution
below the acquisition threshold, which a bare unclassified detection always is. `jam` is the exact
permille here and a coarse band everywhere else — inside this inspector the operator already holds
the capability that the band exists to protect against.

## Electronic-warfare emitters

`/voidcraftdev fixture install` now also installs a `voidcraft:ewar/jammer_array` and a
`voidcraft:ewar/decoy_launcher`, both in `STANDBY` so a fixture install does not silently jam every
scan on the server. Their commanded mode is Science's to change, through
`voidcraft:ewar.set_mode`; their live heat and launch cooldown are runtime state and show up in
neither the component record nor a save, which is deliberate — see
[ADR-0040](decisions/0040-target-locks-guidance-quality-ewar-and-bounded-spoofing.md) D5.

An emitter is silent for four independent reasons, and all four are states the rest of the
simulation can already put it in: standby, unpowered, damaged past its tuned floor, or saturated
with heat. If a jammer appears to be doing nothing, `inspect component` and `inspect power` answer
which of the four it is.

## Building a flyable rig by hand

**A rig no longer has to come from `fixture install`.** Issue #130 registered two placeable
propulsion blocks and the discovery rule that turns them into actuators, so a hull built out of
placed blocks now has real, commandable thrust:

| Block | Component it authors | Rated thrust | Alignment |
|---|---|---|---|
| `voidcraft:thruster` | `voidcraft:thruster/maneuvering` | 250 kN | none — it exists to answer demands off its own axis |
| `voidcraft:main_engine` | `voidcraft:thruster/main_engine` | 2.5 MN | a 15° spinal cone about its own thrust axis |
| `voidcraft:swivel_engine` (prototype, ADR-0197) | `voidcraft:thruster/swivel_engine` | 5 MN | wherever its nozzle points, which turns |

Both are six-way directional blocks. **The block's facing is where the exhaust goes, and the force
on the hull is the opposite** — a nozzle facing north (`-Z`) pushes the hull toward `+Z`, which is
`HelmIntent`'s "forward". Placing one points the nozzle back at you — the same
front-faces-the-player rule vanilla's directional blocks use — so the thruster shoves the hull
away from you: bolt one to a hull's aft face and the ship accelerates forward. `inspect component` prints the authored axis as `forward=`, and
[ADR-0046](decisions/0046-placed-thruster-orientation-and-discovery-refusal.md) is where the
convention and the facing-to-ship-axis boundary are recorded.

Ratings are uniform and sized against the one hull mass this repository has measured: a real 7×7
plate is 122 500 kg, or 2 500 kg per block, so 250 kN holds about ten blocks of structure against
one gravity. The build rule that follows is discoverable by building — roughly one maneuvering
thruster per ten blocks to hover, and more to manoeuvre.

A freshly placed actuator reports `power=0.00` until the power allocator serves it, and ADR-0016
attaches an actuator to a network by adjacency, so **a thruster bolted to bare hull is unpowered
and `inspect propulsion` says `excluded=POWER_STARVED`.** That is the correct reading and not a
defect — feed it from a hand-built power trunk (below) and `inspect propulsion` reports it fed on
the next P5. `/voidcraftdev propulsion setpowerfraction` is not a way around a starved trunk:
`PowerAllocationSystem` owns that field and rewrites it at the next P5, one tick later.

### Building a powered trunk by hand

Issue #127 registered the four remaining power blocks and a placeable reactor core, so a hand-built
hull's actuators, consoles, and shields can now draw from watts a player generated rather than only
from `fixture install`'s rig:

| Block | Component it authors | Default declared capacity | Notes |
|---|---|---|---|
| `voidcraft:power_conduit` | `voidcraft:power/conduit` | — | Issue #33; a conducting path segment, standard link rating |
| `voidcraft:emergency_cable` | `voidcraft:power/conduit` | — | Issue #33; a metered, temporary conduit at a lower link rating |
| `voidcraft:power_breaker` | `voidcraft:power/breaker` | — | starts **closed**; opening it never happens by placing or breaking the block, only through the Engineering console, `/voidcraftdev power breaker` or an overload trip (below) |
| `voidcraft:power_generator` | `voidcraft:power/generator` | 64 W | the auxiliary reactor profile |
| `voidcraft:power_storage` | `voidcraft:power/storage` | 102,400 watt-ticks | a standard core's watts for 100 ticks; feeds at most 1,024 W, charges at most 102 W, and keeps a fifth for life support |
| `voidcraft:power_consumer` | `voidcraft:power/consumer` | 8 W | sheds by priority under `PowerPriority` |
| `voidcraft:reactor_core` | `voidcraft:power/generator` | 1024 W | the **warp-core** reactor profile — the same component type `power_generator` authors, at a declared capacity above `ReactorTuning`'s warp-core threshold |

Every one of these rules has been wired into the composition root since Issue #15
(`PowerDiscoveryRules.registerInto`); what Issue #127 added was the Minecraft blocks themselves and
`reactor_core`'s own rule. `reactor_core` is deliberately not a sixth power-node type — ADR-0017 D1
gives every `power/generator` node a ramped ceiling and a tuning profile chosen by declared
capacity, so placing a `reactor_core` is how a player builds the *warp-core* reactor a
`power_generator` never is, through the exact same `ReactorThermalSystem` and the exact same
Engineering console reactor controls. See
[ADR-0047](decisions/0047-placed-power-blocks-and-the-reactor-core.md).

The breaker is the one block whose blockstate is not fixed at placement: right-click nothing on it
and its visible open/closed state stays whatever the network last committed, re-derived every
server tick from `PowerLinkExtension.closed()` through a bootstrap-supplied read callback — never a
second way to flip the switch. `inspect power` and `inspect component` remain the authoritative
readers; the block's own appearance is presentation only.

Batteries are sized and limited by [ADR-0016 Amendment 1](decisions/0016-power-generation-storage-allocation.md):
a battery holds its core class's watts for 100 ticks and feeds at most a hundredth of that a tick. A battery saved
at an old size (16, 32, 1,024, 8,192 or 65,536 watt-ticks) is resized when it loads, and keeps its energy. When
her plant is lost, the life support lock puts every battery on life support alone. The Engineering console's
order `power.release_life_support_lock` (Lumen: `breaker_order` `life_support_lock_off`) turns the lock off
until power returns. The lock is not saved: after a restart it is judged again from the ship's state. The
Engineering panel reads breakers, batteries and the lock on `voidcraft:power_panel_view` and sends orders on
`voidcraft:power_panel_order` (`PowerPanelNetwork`).

The lock's clock on the panel is how long the locked batteries would keep every working life-support unit
running at its full rated draw, after what the plant still gives, within the batteries' discharge limit; the
shortest locked network sets it. It is timed at full draw because an idle unit asks for nothing. `--:--` means
no battery would be drawn on (the plant carries the air); `0:00` means the lock is off or the batteries are
empty. With the lock off and the plant dead, the batteries stop at the life-support reserve, a fifth of their
size, and the ship goes dark there: the report carries it as `PowerPanelReport.reserve()` (watt-ticks;
`LifeSupportLock.Status.reserve()` on the server).

**Tripping a breaker by overload.** One breaker and no conduit carry 64 W (ADR-0017: 32 W a conduit, 64 W a
breaker), and an engine always draws its rating, a supercapital main engine 256 W. Each fed tick adds
`256 * 1000 / 64 - 1000 = 3,000` stress against a trip at 1,000, so the breaker trips on the first fed tick.
Battery charging cannot do it: charge is capped at what the line still carries.

1. `/voidcraftdev ship spawnfixture <x> <y> <z>`, then `ship list` for its id.
2. `inspect ship <id>`: take the frame's `modelAnchor` and let `A = (floor x, floor y + 1, floor z)`, the cell
   above the plate's centre, as `scripts/power-block-flight-smoke.sh` does. `forceload add` the chunks around it.
3. `setblock Ax Ay Az voidcraft:reactor_core`, `setblock Ax Ay Az+1 voidcraft:power_breaker`,
   `setblock Ax Ay Az+2 voidcraft:main_engine_supercapital[facing=north]`.
4. Within a tick the breaker at `A + (0, 0, 1)` is open and stays open; the Engineering panel names it
   "Tripped by overload" and a `POWER_OVERLOAD` alert and a breaker-open cue follow. `inspect reactor <id>`
   shows `load=256W rating=64W OVERLOADED` for one tick only, so it is easy to miss; nothing closes the breaker
   again but the crew.

`OverloadTripRecipeTest` builds the same three blocks on the same plate in process and checks the rating, the
load, the trip within two ticks and that the breaker is still open 100 ticks later. The recipe has not been run
live.

`scripts/power-block-flight-smoke.sh` drives the whole trunk against a real dedicated server: it
builds the table above into one connected network beside a placed thruster, and asserts from
`inspect power` and `inspect propulsion` that the network forms, the thruster stops reporting
`POWER_STARVED`, and opening the placed breaker through `/voidcraftdev power breaker` isolates the
network exactly as a fixture-installed breaker does.

`/voidcraftdev fixture install` **refuses on a hull that already has placed actuators.** The
allocator finds actuators by capability query with no origin filter, so installing the rig on top
of thrusters somebody bolted on would give roughly double the thrust the rig sized for and a
reactor undersized for the combined load. Break the blocks, or fly the hull you built — with power
you built too, per the table above.

`scripts/block-built-flight-smoke.sh` drives the whole placement path against a real dedicated
server: it assembles a real Valkyrien Skies ship, asserts the hull has no actuators at all, places
thruster blocks in the ship's own shipyard region with `/setblock`, and then asserts from the
server's own `inspect component` output that each nozzle authored thrust on the opposite axis, that
a rotation re-authors the axis, and that breaking a block removes exactly its own actuator. It
never runs `fixture install` — and it asserts that it never did, because a run that quietly
installed one would be measuring the fixture instead of the placement path.

Breaking a thruster off removes its component and re-solves the feasible set, which is what makes
Issue #12's asymmetric-thrust behaviour something an attacker can cause: shoot one side's
thrusters off and the surviving side torques the hull.

## Fitting sensor arrays by hand

Issue #133 makes `voidcraft:search_array` and `voidcraft:survey_array` placeable. Both are
six-way directional blocks: a dish's `facing` is its ship-local `forward=` axis, not a cosmetic
state. `inspect component <ship>` therefore reports a search component as
`voidcraft:sensor/search_array` and a survey component as
`voidcraft:sensor/survey_array`, each with the placed cell, its matching forward vector,
`from=voidcraft:<block>@<cell>`, and `{SENSOR_TOPOLOGY, POWER_TOPOLOGY}` dependencies. If a line
is absent, check `refusedSamples=` first: a directional sample with no readable facing refuses to
author a fictitious omnidirectional sensor.

Both arrays are normal continuous power loads. Place a `reactor_core` or `power_generator` and a
connected `power_conduit` beside the dish, then use `inspect power <ship>` to confirm the trunk;
a disconnected array is intentionally silent because the sweep reads served, not merely demanded,
watts. Search is wide and short-ranged; survey is narrow and can earn analysis. Their cell centre
and facing both enter the server's sweep geometry, so turn a dish toward its target and fit it where
its range/arc can reach. See
[ADR-0054](decisions/0054-placed-sensor-arrays-and-directional-sensing.md).

`scripts/block-built-sensor-smoke.sh` drives the real dedicated-server placement path: a fresh
fixture hull, placed core/conduit/search/survey blocks, inspector provenance/axis/dependencies,
rotation, and removal. A headless server terminal has no seated Science or Tactical observer, so it
does not fabricate a client contact; `SensorArrayPlacementIntegrationTest` covers the real
authoritative sweep and its two-observer disclosure boundary.

## Scanning in space (`inspect survey`)

ADR-0184 adds `voidcraft:long_range_array` and the four survey instruments (`planet_scanner`, `deep_planet_scanner`,
`stellar_scanner`, `space_sensor`), each in five classes (`_light`, standard, `_capital`, `_supercapital`,
`_strategic`). Each is a six-way facing block and a continuous power load, fitted like an array above. The long-range
array is a ship sensor array that only listens (passive, all round, BASIC at best); it shows in `inspect component` as
`voidcraft:sensor/long_range_array`. The instruments show as `voidcraft:sensor/<name>` under the capability
`voidcraft:sensor/survey_instrument`, which the ship sweep never reads.

`/voidcraftdev inspect survey <ship>` prints, in order: the operator's sensor switches and where they came from; the
ship's survey log summary; her charting **reach** (what her working planet, far planet and solar system scanners add to
the navigation survey); her **flare forecast** horizon; then each logged object nearest first, with its class, its
deepest reading, its distance and world bearing from her (0 north, 90 east), its uncertainty, radius, whether it is
built and shows life signs, and an anomaly's strength. It prints no coordinate. A ship outside `voidcraft:space` has no
distance or bearing. At most 24 rows; the summary says how many were left out.

Last comes what her instruments read ahead of her in warp (ADR-0193): `survey ahead in warp: none`, or `survey ahead in
warp: toward <system> by <lane>` with each charting instrument's class and how far it has got (`done`, or a percentage),
then `found ahead, newest first:`, one line a find (`<key> <LEVEL> by the <instrument> (<CLASS>) at tick <n>`), and how
many older finds were left out. A ship with no charting instrument working while in transit has none.

Typical faults: an instrument that adds nothing is unpowered, below its minimum health or switched off by the operator
(`sensors.survey_from_afar=false`); an empty log with a space sensor fitted means nothing is in its range, or scanning in
space is off (the first line says so).

## Building a shield array by hand

**A shield array no longer has to come from `fixture install` either.** Issue #131 registered a
placeable `voidcraft:shield_emitter` block and `ShieldDiscoveryRules`, the discovery rule that
turns a placed one into a `voidcraft:shield/emitter` component. An emitter a player places helps the face of the
hull it is **on**, whichever way it is turned: anywhere on top of the ship, DORSAL; anywhere on her bow, FORWARD; and
so on for all six faces. The ship's own blocks within four cells of it decide (the side pointing away from them;
`ShieldEmitterMount`), and are read again whenever a block near it changes. An emitter no player placed (every stock
hull's, and every one in a world saved before emitters remembered it; their block has `placed=false`) serves the
region its ship-local cell classifies into against the ship's own fitted field box, the same way a hit is
classified, re-derived whenever the box moves or an emitter appears or disappears. From the console,
`/setblock <x> <y> <z> voidcraft:shield_emitter[placed=true]` is the state a player's placement gives; a bare
`voidcraft:shield_emitter` is unplaced. See
[ADR-0048](decisions/0048-shield-emitter-block-placement-and-region-association.md) and its Amendment 1 for why: on a
flat hull such as the Endeavour the position rule gives only the middle strip of her roof to Dorsal, so thirty
emitters set on her roof had made a Dorsal face of nineteen. An emitter placed before this change helps its new face
once it is broken and placed again.

`/voidcraftdev inspect shield <ship>` reports each region's live emitter count, so placing several
emitters on one face and none on another shows up directly as that region gaining emitter-backed
recharge while the bare one has none. `/voidcraftdev shield hit <ship> <x> <y> <z>` against a
block-built array resolves the same way it does against a fixture-installed one, because both are
the same component type read through the same region state — nothing about hit resolution knows or
cares how an emitter was registered.

A freshly placed emitter is unpowered until the allocator serves it, for the identical
adjacency reason a freshly placed thruster is: `PowerAllocationSystem` has attached shield
emitters to a network by adjacency since Issue #21, with no origin filter, so a block-placed
emitter bolted to bare hull is `ISOLATED` exactly as a block-placed thruster is
`POWER_STARVED` — and exactly as with thrusters, the only power blocks registered today are
`voidcraft:power_conduit` and `voidcraft:emergency_cable`, so a fully hand-built hull cannot yet
demonstrate real recharge until [Issue #127](https://github.com/CrazyMan28/voidcraft-prime/issues/127)
registers a placeable generator.

`ShieldEmitterTypes.EMITTER_BLOCK` reuses `voidcraft:shield_emitter`, the id
`ProductionMaterialCatalog` has priced as a `ship_system` since Issue #24, exactly as the thruster
blocks reused ids `ProductionMaterialCatalog` already named.

`scripts/block-built-shield-smoke.sh` drives the placement path against a real dedicated server,
the same negative-control shape `scripts/block-built-flight-smoke.sh` uses: it asserts the hull has
no emitters, places `voidcraft:shield_emitter` blocks with `/setblock`, and asserts from
`inspect shield` and `shield hit` that a block-built array behaves the way a fixture-installed one
does — and that no run ever called `fixture install`.

## External TNT across a shield boundary

`scripts/shield-boundary-tnt-smoke.sh` is the live acceptance run for
[ADR-0064](decisions/0064-generalized-shield-damage-boundary.md). It boots one dedicated server,
assembles two real Valkyrien Skies ships, commits the target's six-deck cascade hull as ordinary
blocks, authorizes only the explicit server-world environmental actor, and summons vanilla TNT
outside the visible bubble with enough downward motion to cross its DORSAL shell in one tick. A
vanilla TNT carries 64 energy (the catalog's own TNT blast), and the issue21 profile's DORSAL face
holds 96. The run asserts one moving contact is held (96 to 32) without a durable breach, a second
collapses the face, and a later blast breaches the block-built hull through the down face. It also
spawns TNT inside the visible bubble's gap above the roof and inside the hull, checking that both
damage nearby hull stone without a shield hit. `inspect shield` proves the moving TNT's committed
contact was anchored outside the hull with the primed-TNT contact cause.

`scripts/explosion-ingress-smoke.sh` is the same boundary and nothing else, headless and with no
client, plus the scale: it fires creepers of radius 4, 16, 32 and 64 (`ExplosionRadius` in the
summon's NBT) into capital armour and counts the cells each cut with `/clone ... filtered`. An
explosion's energy is 64 × (radius / 4)³ (ADR-0064's October 2026 amendment), so the counts must
rise with the radius while the plan's unit budget has room. `-Dvoidcraft.bridgeDiagnostics=true`
makes the bridge log one `voidcraft/explosion-ingress` line per explosion that reached a ship: origin,
radius, hull cells taken from the vanilla engine, ships submitted, and the energy each carried.

## Boarding a pressurised ship from vacuum

**This is the walkthrough Issue #129 exists for**: getting a player inside a pressurised hull, in
space, without killing the crew. It needs `-Dvoidcraft.devCommands=true` and permission level 4, and
a hull you have already sealed by hand — [`docs/atmosphere-blocks.md`](atmosphere-blocks.md) has that
part.

Build the lock. It is three blocks and a power run:

| Block | Where | Why |
|---|---|---|
| `voidcraft:pressure_door` | in the wall between the lock and the cabin | the inward door |
| `voidcraft:pressure_door` | in the outer hull of the lock | the door to space |
| `voidcraft:airlock_controller` | anywhere touching the lock's air | the cycle's own state |
| `voidcraft:power_conduit` | reaching both doors and the controller | the pump and the door motors |
| `voidcraft:power_generator` (or `reactor_core`) | on that trunk | watts for all three |

A lock is any compartment with **one** door to vacuum and **one** door to somewhere else. Nothing is
paired by hand; the controller serves the room it is bolted to. Two doors to space, two doors inward,
or one door that touches three rooms is reported as `AMBIGUOUS_LAYOUT` rather than guessed at; a door
wider than the cycle drives is `APERTURE_TOO_WIDE`, because that is a hangar and a different mistake.

Then:

1. `/voidcraftdev inspect component <ship>` — confirm the controller was discovered from the block:
   the line reads `voidcraft:atmosphere/airlock_controller ... from=voidcraft:airlock_controller@<cell>`.
   Note its `component#N` id, and the two doors' ids.
2. `/voidcraftdev inspect airlock <ship>` — the row should read `phase=IDLE stall=NONE`, with the
   parked line naming the lock and both apertures. If it says `NOT_AN_AIRLOCK`, the room does not
   have both doors; if `NO_COMPARTMENT`, the block is not touching the lock's air.
3. `/voidcraftdev inspect atmosphere <ship>` — the lock and the cabin should both be near 101325 Pa,
   and the `ledger` line should be quiet. Write the cabin's pressure down; step 8 checks it.
4. Try to open the outer door directly: it must be **refused**. Through a Damage Control console the
   refusal is `COMPONENT_UNAVAILABLE`; `inspect airlock` then names the interlock verdict
   `REFUSED_DIFFERENTIAL` with the differential that decided it. This is the acceptance criterion
   "opening a door across a documented pressure differential is refused with a typed fault".
5. `/voidcraftdev airlock cycle <ship> <controller> exterior`. Watch `inspect airlock`: the phase
   moves `EQUALISING → UNLOCKED → RESEALING → IDLE`, and `inspect atmosphere` shows the lock's
   pressure falling while the **cabin's barely moves** — the pump sends the lock's air into the ship
   rather than venting it.
6. Walk out through the open outer door while the phase is `UNLOCKED`. It holds for
   `AirlockTuning.defaults().unlockedHoldTicks()` — five seconds — and then reseals on its own,
   whether or not you are still standing in it. If you are, the reseal reports `DOOR_REFUSED` and
   retries rather than closing on you.
7. From outside, `/voidcraftdev airlock cycle <ship> <controller> interior`. The lock repressurises
   from the cabin and the inward door opens. Walk in.
8. `/voidcraftdev inspect atmosphere <ship>` again. The cabin's pressure should be within a percent
   or two of what you wrote down in step 3, and the `ledger` line should account the difference as
   vacuum loss — the few hundred pascals left in the lock each time the outer door opened. **No moles
   are created or destroyed outside that term.**

To see the cycle stall rather than complete, open the breaker feeding the trunk
(`/voidcraftdev power breaker <ship> <breaker> false`) and cycle again: `inspect airlock` reports
`stall=UNPOWERED` with `power=0/48W`, the phase stays `EQUALISING`, and the door does not move.
Closing the breaker resumes the same cycle.

To see the manual override, run `/voidcraftdev airlock override <ship> <outer-door>` on a pressurised
lock. The door opens across the differential the interlock refused in step 4, and the lock vents. That
is the documented cost; what it cannot bypass is in
[ADR-0049](decisions/0049-pressure-interlock-airlock-cycle-and-exterior-access.md) D7.

## Firing at a hull on a live server

`scripts/torpedo-cascade-smoke.sh` is the automated version of this, and it is the run to read for
the exact console lines; by hand, on a flat world with `-Dvoidcraft.devCommands=true`:

1. `forceload` the area, `ship spawnfixture <x> <y> <z>` on the ground, `ship list` for its id,
   `inspect ship <id>` for its `modelAnchor`, and `forceload` the shipyard chunks around it.
2. `fixture cascade <id>`. Note `aimWorld=(...)` in the reply.
3. Spawn a second plate **on the ground** 200 m west of `aimWorld` — a plate assembled in the air
   falls — and `/setblock` a `voidcraft:launcher_mount[facing=east]` on a stone column at the aim
   point's height, a `voidcraft:launcher_magazine` beside it, a `voidcraft:reactor_core`, and a
   `voidcraft:tactical_console` on the plate.
4. Write `ship.<target>=actor:1` to `<world>/voidcraft/damage-claims.txt` and
   `/voidcraft protection reload`.
5. `inspect component <target>` for the door's id; `door <target> <door> open`, then `automatic`.
   Wait for `inspect atmosphere` to show both Deck 6 rooms pressurised — only Deck 6 has life
   support, so the other decks of a hull built from blocks stay at vacuum.
6. `fire <attacker> <launcher> <target>`, then `inspect component|power|atmosphere|propulsion|shield
   <target>`. Expect the critical conduit gone, the forward run on a network with `gen=0`, one room
   `BREACHED` and venting, the door `closed`, and the starboard thruster `excluded=POWER_STARVED`.

Two things differ from Issue #31's in-process gate on purpose and are worth knowing: discovery puts
the Deck 5 emitter on `DORSAL`, so the starboard hit meets an uncharged `STARBOARD` region and is bypassed;
and the round is unguided, because nobody holds a lock on a headless server.

## Towing with a tractor beam

`scripts/block-built-tractor-smoke.sh` (Issue #274) is the automated version, on two hulls nobody
installed a fixture on; by hand, on a flat world with `-Dvoidcraft.devCommands=true`:

1. `forceload` the area and `ship spawnfixture` two plates on the ground about 24 blocks apart along
   +X. `ship list`, then `inspect ship <source>` for its `modelAnchor` and `forceload` its shipyard
   chunks.
2. `/setblock` a `voidcraft:tractor_emitter[facing=east]` one cell past the source plate's east edge
   on the plate's own layer, a `voidcraft:reactor_core` on top of it, and a
   `voidcraft:tactical_console` on the plate. `inspect component <source>` should show one
   `voidcraft:tractor/emitter` with `forward=(1.0,0.0,0.0)`: the facing is the beam axis, not its
   opposite as a thruster's is.
3. `tractor <source> <emitter> pull` (or `hold`, `push`, `release`).
4. `inspect tractor <source>` shows the link, the latched cell on the other hull, the strain and the
   equal and opposite wrench on each end; `inspect flight <source>` and `inspect flight <target>`
   show the same force, negated, on line 4b.
5. Break the emitter block: the link ends as `EMITTER_DESTROYED` and both 4b lines read `none`.

Two plates resting on the ground are held by contact and friction, so a pull between them is not
guaranteed to slide either one; the run proves the forces reach the one frame each ship publishes,
not how Valkyrien Skies answers them. See [`tractor-beams.md`](tractor-beams.md) and
[ADR-0072](decisions/0072-tractor-beam-simulation.md).

`/voidcraftdev scenario tow` builds the whole thing on ice pads instead — a tug with three emitters, a
dead drone, a crewed corvette and the shielded Bastion — and plays a refusal, an overstrain and a full
tow through the Tactical keys; see [`quick-combat-scenarios.md`](quick-combat-scenarios.md) ("Tow").
`scripts/combat-scenarios-live.sh tow` is its live run with a real client, which is what records the
hulls moving.

### Towing on a tether and docking a craft (ADR-0081)

On the same two plates, `tractor <source> <emitter> length 30` and then `tractor <source> <emitter>
tow` latch a TOW: `inspect tractor <source>` reads `mode=TOW` with `towTo=30.0m`, and the beam applies
force only while the target stands beyond 30 m. `length 40` pays it out; `release` lets go at once. The
graded blocks `voidcraft:tractor_emitter_light` (0.5 MN, 64 m) and `voidcraft:tractor_emitter_capital`
(12 MN, 160 m) place and discover exactly as the standard one does; `inspect tractor` names each one's
class. A capital emitter asks for up to 1,440 W, so feed it from a `reactor_core_capital`, which is
coolable at its whole 4,096 W.

`dock` needs a dock point, which only a hangar bay registered with the hangar service is: in
`scenario hangar`, `hangar launch <bay>`, then `tractor <tender> <bay emitter> dock` (the bay's
`voidcraft:tractor_emitter_capital` looks out of the bay at where a launch sets the shuttle down, so its
boresight finds her; `inspect component <tender> voidcraft:tractor/emitter` names it). `inspect tractor
<tender>` then counts `dist=` down to `DOCKED`, and `hangar recover <bay>` recovers her while the beam
holds her, which ends the link `TARGET_GONE`. On any other
hull `dock` is refused `NO_DOCK_POINT`, and on a hull that is not the craft of one of her bays
`DOCK_UNFIT`. `/voidcraftdev scenario capture` plays all of it through the Tactical and Helm pipelines; see
[`quick-combat-scenarios.md`](quick-combat-scenarios.md) ("Capture").

## ENGAGE ALL from the console

ADR-0087's automation fights every contact the ship's sensors hold that its rules allow, one after another,
through her own Tactical and Helm consoles' commands; the Tactical console's **ENGAGE ALL** key is how a player
orders it, under weapons-free rules ([`tactical-console.md`](tactical-console.md), "ENGAGE ALL";
[ADR-0096](decisions/0096-console-engage-all-weapons-free-and-screenless-server-seats.md)). A target that no longer
shows a weapon is set aside while another still does (`#N shows no weapon after S s under fire: set aside for
#M`), and fought again once nothing armed is left. Its seats are server seats with no screen: nothing they know
reaches a player's console or HUD. From the server console:

1. Build a ship with a Helm console, a Tactical console, sensors and weapons, and nobody seated at either
   console: `scenario fleet 3` (then `scenario fleet start`) for corvettes that fire on her, or
   `ship spawn endeavour` and two or three `ship spawn drone <x> <y> <z>` around her for targets that never
   shoot back.
2. `/voidcraftdev engage <her id> on` against the fleet; against drones, `engage <her id> on all`, because a
   drone never fires and so never reads HOSTILE (`on` alone should read `complete, 0 done` once her sensors
   have classified them).
3. `/voidcraftdev inspect combat <her id>`: `ENGAGING under HOSTILE rules`, `lease held` twice, a doctrine,
   a target with its score, `autopilot FOLLOW`, and fire presses climbing. Run with
   `-Dvoidcraft.bridgeDiagnostics=true` to see each volley press's answer on `voidcraft/fire-result`.
4. Take its target away — the fleet's corvettes are destroyed by her fire; a drone with `ship despawn
   <number>` — and `inspect combat`'s decisions read `#N is no longer held by her sensors`, then the next
   target. With none left: `ENGAGEMENT COMPLETE ... holding station and watching` and `autopilot HOLD`.
5. `/voidcraftdev engage <her id> off`, or sit down at her Helm or Tactical console and press DISENGAGE or any
   other control, and `inspect combat` reads `OFF; last engagement ... ended DISENGAGED` (or `CREW_TOOK_HELM`,
   `CREW_TOOK_TACTICAL`). Sitting down alone only watches (ADR-0096 D5), at any Helm or Tactical console of a
   ship that has several, as the USS Cosco does (ADR-0100: her Helm seat is at her lowest-numbered Helm console, her
   Tactical seat at the console that ordered it, and a second bridge's consoles watch, take and disengage the same
   way). A seat that already held its console's lease when it started, or a Helm lease without the flight token, is
   not a watcher: see ADR-0100 D2.

While `SEARCHING` with no target it is either still in its first ten seconds or holding off completion
for a contact her sensors hold but have not classified (`classifying N new contact(s)`); ADR-0087 D3.
The target line gives her belief's scan tier and the width of its position estimate (`TRACKED at
BETTER, estimate ±2.2 m`): fire control aims at that estimate, so a target much smaller than it is
missed more often than hit, however good the lock reads. `EngageAllIntegrationTest` is the in-process
run; `destroysTwoHostilesWithItsOwnFireOneAfterTheOtherThenHoldsStation` is the one where her own fire
destroys two targets in turn.

## Ship automation (`automation`, `inspect automation`)

ADR-0147's Automation Console, from the server console. Edits land in the same per-ship book the console's do, with
the suite's server-origin grant in place of a seat at the console; what a rule then does is pressed from the ship's own
consoles and decided by the station pipeline, exactly as from the console.

- `/voidcraftdev automation <ship> list` (or `inspect automation <ship>`): the revision, the engine's line (running or
  suspended, queued commands, its seat), the switches, the last edit and who made it, one line per Systems card, one
  line per rule with its state, reason and firings and its sentence, and the journal.
- `automation <ship> add <template>`: adds a starter rule, switched off. Templates: `breach-stop`, `hit-engage`,
  `reactor-scram`, `red-alert-shields`, `shield-power`.
- `automation <ship> enable|disable|run|delete <rule>`: by rule number.
- `automation <ship> switch <return_fire|course_keeper|custom_rules> <on|off>`.

A walkthrough on the Endeavour (`ship spawn endeavour`):

1. `automation <her id> add shield-power`, then `enable 1`.
2. `shield hit <her id> ...` until a face collapses (or `inspect shield`).
3. `inspect automation <her id>` shows rule 1 ACTIVE, `fired: a shield face collapses`, and the journal
   `set power pips: shields 8 pips: done`; `inspect flight` line `1a` ends `power=E2 S8 W2`.
4. Sit at her Helm as a player and press `run 1`: the rule is WAITING, "a crew member holds the helm console", and
   nothing is pressed past you.
5. `automation <her id> switch return_fire off`, fire at her from another ship: `inspect combat` and the console's
   card say she did not answer because her crew switched return fire off.

`scripts/automation-console-smoke.sh` does steps 1, 3 and 5 on a dedicated server and across a restart.

## Hull defense (`defense`, `inspect defense`)

ADR-0148's hull polarization and stealth field, set on one ship as her Defense Console sets them,
with the suite's server grant in place of a seat at the console ([`hull-defense.md`](hull-defense.md)):

```
/voidcraftdev defense <ship> polarize on|off
/voidcraftdev defense <ship> power <1-4>
/voidcraftdev defense <ship> stealth off|camouflage|cloak
/voidcraftdev defense <ship> fields clear
/voidcraftdev defense <ship> strike <section> <energy> [n]
/voidcraftdev inspect defense <ship>
```

A refused order says why (`NO_EMITTER`, `NO_DEVICE`, `MODE_EXCLUSIVE`, `IN_RECOVERY`, `INVALID_VALUE`, ...). Breach
containment has no switch: it is up whenever the ship has power. `fields clear` collapses every breach field of the ship
and removes its blocks, and they do not re-form; the holes stay open. `strike` sets off one blast just outside the
n-th of a section's outermost exterior cells (through the damage engine, as `damage inject` does), so a script can hit
her plating without knowing her coordinates.

`inspect defense` prints, in order: the ship's settings, power demand and served, and how many exterior cells her shell
scan found; each section's state, charge against capacity, restoration a tick, whether it is paused after a hit, and how
many of its exterior cells are covered; each emitter and cloaking device (class, working, heat, tripped, watts); each
breach field (phase, cells, integrity, its emitter, recovery countdown, last fault); the stealth field (mode, phase,
progress, engine load, stability, concealment, the devices' rating, whether weapons are locked, last fault); how many
field blocks were written and how many unowned ones removed; and for every player online whether the server counts them
aboard (by seat or by room) and whether her exterior is hidden from them.

## Hull surface index (`surface`, `inspect surface`)

Issue #661's hull surface index ([ADR-0164](decisions/0164-hull-surface-index.md)): for a demanded hull, which cells
near a ship-local box are occupied and which face outside air, labelled `UNKNOWN` or `STALE` whenever it does not
know. Nothing is read for a hull nobody demands. The collision tracker (#645) demands the hulls it checks; this
command holds one by hand:

```
/voidcraftdev surface <ship> demand            hold her for 600 ticks; her sections are read 32 a tick, shared
/voidcraftdev surface <ship> demand <x y z>    the same, reading the sections round a 16-cube box at that cell first
/voidcraftdev surface <ship> query <x y z>     one 16-cube query round that cell: its freshness and per-state counts
/voidcraftdev inspect surface <ship>
```

`inspect surface` prints, in order: the server's totals (hulls held, memory against the 256 MiB cap, refused demands,
evictions, queries, sections read); her coverage (sections read of her section box, unread, not resident, dirty);
staleness (the revision read against the revision observed, and how long after her first demand she was read through);
her air pockets and how many are not yet proven inside or outside; her memory; her cost (last and worst tick, sections
read, air-graph rebuilds with the last one's time, and how many removals were taken in place); and her coarse bounds.
It prints counts, never cells: the index is interior layout, which is why it stays behind the flag.

## Transporter installations (`inspect transporter`)

ADR-0152's transporter machinery ([`transporters.md`](transporters.md)). A core binds the pads, emitters and pattern
buffers within its binding radius (8, 12 or 16 blocks by class; a part two cores reach equally goes to the lower key),
and an emitter belongs to the pad 3 to 6 cells below it in the same column:

```
/voidcraftdev inspect transporter <ship>
```

prints one line for each installation's core (component key, class, cell, operating state, OFFLINE or IDLE, demand
against what the last power solve served it, heat against capacity with its alarm and `TRIPPED`, pads in service
against the class's pad count, range), then a line for each pad (with the emitter over it, or `none`), each emitter,
and each buffer (`served` or `unserved`). An installation is IDLE only while its core is in service and was served its
idle watts; a core with no conduit to a supply, an inoperative or destroyed core, is OFFLINE. Nothing transports yet
(T3 adds operations), so heat only falls. The blocks show the same state: a block whose installation is IDLE glows,
a DEGRADED one shows its red fault glow, and anything else is dark.

Then a `projector` line for each holographic projector table (class, cell, state, and `drawing=true` while a console
is bound to it and it is served), and an `operations:` line before the operation rows. Those rows name targets, so they
are read through `PermissionedTransporterInspector`, rate-limited and audited like `inspect lock` under the suite's
`server-console` principal; a refused read prints `operations: refused=<why>`. Each operation row ends
`destinationHeld=`, whether a distant destination is held loaded (plan section 7).

```
/voidcraftdev transporter <ship> lock
/voidcraftdev transporter <ship> energize
/voidcraftdev transporter <ship> abort
```

press LOCK, ENERGIZE and ABORT on the ship's first installation (lowest core key) with the suite's server grant, on
whatever the console last chose; the transport is decided exactly as it is live, and a refusal is printed by its
fault. With `-Dvoidcraft.bridgeDiagnostics=true` every transporter command the pipeline decides and every stage change
of every installation is logged on `voidcraft/transporter` (DEBUG without the flag); a `RATE_LIMITED` refusal is logged
once per session a second.

```
/voidcraftdev transporter <ship> stats [reset]
```

prints the transporter's own share of the server tick over the last minute (`TransporterTickTimer`): the P3 demand,
P6 step, P7 resolve and P8 commit calls of every ship summed each tick, as mean, p50, p95, p99 and max in ms, and how
many ticks went over 2 ms. It does not count the transporter's other server work: its console views and projections
(sent from `TransporterNetworking` at the end of the tick), the inbound command ingest, or what runs after P8 (recalls,
brig fields, the involuntary warnings, the landing-site walks, personnel sensing, the appearance shells and the
beacons' and communicators' saves). It is server-wide; the ship names none in particular. `reset` starts a measurement window
clean. `scripts/transporter-load-measure.sh` reads it (plan section 20.1). Every verb above may stand alone: before
2026-11-07 the grammar wanted an argument after it, so `authorize`, `release`, `lock`, `energize` and `abort` answered
"Unknown or incomplete command".

### Refitting an older ship (`transporter <ship> refit`)

```
/voidcraftdev transporter <ship> refit <endeavour|strake|bastion> <ox> <oy> <oz>
```

fits a ship built before ADR-0157 with her class's transporter, where `<ox> <oy> <oz>` is the ship-local cell her
blueprint's origin is at. It places each transporter block, the console and each conduit cell of the class's current
blueprint only where she has air or plain structure (deck, plating, armour, wall panel, a light), and refuses the whole
refit, naming up to eight cells, when any of them holds anything else. A ship that already carries it is told so and
left alone. `inspect transporter` then shows the installation; the `operation core` line under it shows the stage, the
chosen pads, the lock, the capacitor, the passengers, the cooldown and the last fault.

```
/voidcraftdev transporter <ship> window <forward|aft|port|starboard|dorsal|ventral> <1-200>
```

stands one of her shield regions down for a transport window (ADR-0156), as Tactical's
`shield.open_transport_window` does; it is raised again when the window closes.

```
/voidcraftdev transporter <ship> scan <ship-key|none>
/voidcraftdev transporter <ship> pattern <life-sign|none>
```

start or stop her first installation's transporter scan of another ship, and hold or release a pattern lock on one of
the life signs it tracks (ADR-0155, [`transporters.md`](transporters.md) "Life signs"), as the console's SCAN and
PATTERN keys do. The scan is refused (`NO_SCAN`) unless one of her observers holds that ship at DEEP. Under each
`operation core` line `inspect transporter` then prints the scan (`held`, `tracking`, `jammed`, `shielded`), each
life sign the scan tracks with its name, cell, age, `LOST` and `SCRAMBLER`, and the pattern lock's hold, quality and
fault. Names and cells are shown here because the suite is level 4; a console only ever receives them under the
disclosure rules.

```
/voidcraftdev transporter <ship> authorize [off]
/voidcraftdev transporter <ship> involuntary <brig|space>
/voidcraftdev transporter <ship> release
```

give or withdraw the Captain's authorization of involuntary transport, start one from her first installation's pattern
lock, and release her brig receivers' prisoners (ADR-0156 D5, ADR-0152 Amendment 14), as the Captain's and the
Transporter console's keys do. The server's rules still decide: with `involuntary` off in
`config/voidcraft-transporter.properties` the transport is refused `INVOLUNTARY_DISABLED`, as it is live.

```
/voidcraftdev transporter <ship> inhibitor <n> <off|hostile_only|lockdown>
```

sets her n-th transport inhibitor (1-based, in key order) as the Transporter, Defense and Damage Control consoles' keys
do; the mode is written at this tick's commit and kept on the component (plan section 5.8, ADR-0152 Amendment 15).
`inspect transporter` lists each inhibitor: its class, cell, mode, whether it is working and the rooms it protects.

`-Dvoidcraft.transporter.faultPause=<BEFORE_INTENT_ACK|AFTER_INTENT_ACK|BEFORE_RELOCATE|AFTER_RELOCATE_BEFORE_COMMITTED|AFTER_COMMITTED>`
(with `-Dvoidcraft.devCommands=true`) logs `TRANSPORTER_FAULT_POINT <point>` and sleeps 5 s when an operation reaches
that point, so a crash-recovery run can kill the server there (plan section 19.6).

## Crew work (`crew`, `inspect crew`)

ADR-0112's shared crew framework is how crew without a player behind them are given work. Today that means the
developer's `crew` command; next it is #45's NPC crew and #46's enemy command. Work is posted to a ship's task
board, an enlisted actor of the right role takes the best-scoring task it can do, and it acts the way a player
would: from a server seat at one of the ship's consoles, or through the repair gate a tool reaches. Every refusal
the pipeline gives a player, it gives the actor. From the server console:

1. `scenario sandbox ship endeavour`, or any ship with a Helm console and nobody at it.
2. `/voidcraftdev crew <her id> enlist helm`. The reply names the actor's key.
3. `/voidcraftdev crew <her id> order throttle 45`. The reply is `POSTED task#1 (dev:helm-throttle)`.
4. `/voidcraftdev inspect crew <her id>`. The journal shows the task selected, dispatched and its result applied,
   and it is listed as `ended task#1 COMPLETED APPLIED`. `inspect helm` shows the lever at 45%.
5. Sit at any of her Helm consoles as a player, then post `order throttle 90`. The task waits as `WAITING_RETRY` with
   `last=REFUSED NO_CONTROL_LEASE (retryable)`, and the lever does not move. It retries on a doubling backoff from one second.
   Leave the console within its five attempts (about fifteen seconds) and it is carried out; otherwise it ends
   `FAILED RETRIES_EXHAUSTED`.

**Damage Control.** An actor enlisted with `damage_control` and a tool sees what her Damage Control console lists,
posted as `dc:<kind>:<x>,<y>,<z>...` tasks. A repair work order becomes a repair started through the same gate a
player's tool uses. On a live server that gate asks for a player holding the tool within reach, so a bodyless actor
is refused there. That is the truthful answer until #45 gives crew a body. Decompression and hazard tasks have no
crew action yet: they are parked, wake nobody, and an idle actor says `NO_ACTION_AVAILABLE`; a blocked task is parked
the same way and named `UNREACHABLE`. `CrewFrameworkIntegrationTest` is the in-process run where the repair goes
through, with the actor admitted by the scripted crew's roster as the developer scenarios are.

**Persistence.** Each ship's crew and board are saved to `<world>/voidcraft/crew/ship-<key>.dat` from P10 when they
change, and every ship's on shutdown. Work that was held comes back `OPEN` after a restart, because the seat it was
held through did not survive. `identities.dat` beside them keeps the next actor serial and task id, so no key or id is
minted twice. An unreadable file is logged and moved aside as `ship-<key>.dat.unreadable` or
`identities.dat.unreadable` (then `.unreadable-2` and so on), where nothing overwrites it; a ship whose file has not
been installed yet, because she has not been active since
the restart, is never saved over. Anything a file held that could not be installed is journalled `NOT_RESTORED` with
why.

**What reads what.** The journal line for every decision names its reason: `ROLE_NOT_HELD`, `EQUIPMENT_MISSING`,
`UNREACHABLE`, `RESERVED_BY_OTHER`, `NO_STATION`, `NO_ACTION_AVAILABLE`, `STALE_RESULT`, `NOT_RESTORED` and the
rest of `CrewReason`. A task that never starts is explained by its rejection or by the actor's idle reason; one that
started and did not finish is explained by its last outcome and fault — a crew seat that yielded its console to a
player is `INTERRUPTED` with the fault `STATION_YIELDED`. Actors the planning budget left for a later tick are
counted in the header's `plans deferred`, not journalled.

**Live check.** `scripts/crew-work-smoke.sh` runs this walkthrough on a real dedicated server, on the fixture cascade
hull (`ship spawnfixture`, then `fixture cascade`), over two boots of one world. The first boot enlists a Helm actor
(key `4700000000000000001`), carries out `order throttle 45` through the Helm's handler, suspends the actor and
shows `order throttle 70` staying `OPEN`, and checks that shutdown wrote the ship's file and `identities.dat`. The
second boot checks that the actor came back still `SUSPENDED` with the order still `OPEN` and journalled `RECOVERED`,
that a new actor gets `4700000000000000002`, and that resuming the first one carries the order out to 70%. It prints
`ok` or `FAIL` for each check and ends with one `PASS` line; logs and the summary are in `build/reports/runtime/`
(`crew-work-smoke*.log`, `crew-work-smoke.txt`). It needs nothing beyond `scripts/dedicated-server-smoke.sh`'s
prerequisites. A headless server has no player to sit down, so humans-first is proved in process
(`StationCrewActionsTest`, `CrewFrameworkIntegrationTest`).

## Fighting the Issue #171 engagement

`scripts/combat-scenario-smoke.sh` fights Issue #171's whole two-ship engagement on one dedicated
server with one development client (`Gunner`) under Xvfb. It records the fight to
`build/reports/combat-scenario/engagement.mp4` and then runs `scripts/combat-scenario-assert.py` over
the server and client logs. It needs `Xvfb` and `ffmpeg` on the path and takes about fifteen minutes.

- [`verification/issue-171-combat-scenario/`](../verification/issue-171-combat-scenario/README.md)
  has the beat table and the measurements.
- [ADR-0057](decisions/0057-first-playable-combat-scenario-and-its-live-rig.md) has the design.
- [`docs/combat-scenario.md`](combat-scenario.md) ("The live rig") has every block.

The script copies two evidence classes into the source tree for the one run: `CombatCrew` on the
client and `CombatTickProbe` on the server. It restores both on exit, including after Ctrl-C or
TERM. It refuses to start if an earlier run was killed too hard to restore; its message names the
two commands that clean up.

By hand, on a flat world:

1. **Configure the server.** Set `online-mode=false` and `spawn-protection=0`, run with
   `-Dvoidcraft.devCommands=true`, and raise Valkyrien Skies' `shipLoadDistance` to at least 320.
   Give the player `op` (a repair needs permission level 2), a `voidcraft:conduit_splicer`, and
   `voidcraft:power_conduit`.
2. **Lay packed ice** one block under the ground where the ships will stand. On plain ground,
   friction tips a hull this tall over when its engines fire.
3. **Build the Resolute.** `forceload` the area, then run `ship spawnfixture <x> <y> <z>` and
   `inspect ship <id>`. `forceload` the shipyard chunks around its `modelAnchor`, then run
   `fixture cascade <id>`. Paste the lines that
   `python3 scripts/combat-scenario-layout.py resolute "<origin>"` prints, where `<origin>` is the
   `origin=` in the cascade reply. They add the weapon pod, the engines and the roof bridge.
4. **Cap the cores.** Run `inspect component <resolute> voidcraft:power/generator`. For each core,
   run `reactor settarget <resolute> <core> 450` and then `reactor restart <resolute> <core>`. A
   placed warp core cannot shed its declared 1024 W (#241).
5. **Fly.** Stand on the roof, right-click the Helm console, and press Forward and then All Stop.
   Then right-click the Tactical console.
6. **Place the raider.** Run `inspect ship <resolute>`. Then
   `python3 scripts/combat-scenario-layout.py world <server log> <resolute> "<aim>" centre` gives
   the aim cell's world position, where `<aim>` is the cascade reply's `aim=`. Spawn the raider's
   plate 200 m west of that and 6 m further along `+Z`, then run `inspect ship <raider>`.
   `layout.py raider-cells <server log> <raider> "<aim world x y z>"` prints the three arguments
   that `layout.py raider` takes; paste its lines. Cap the raider's cores the same way. In
   `<world>/voidcraft/damage-claims.txt`, write `ship.<raider>=<your UUID>` and
   `ship.<resolute>=actor:1`, then run `/voidcraft protection reload`.
7. **First volley.** At the Tactical console, press Next Target, then Fire W1, then Launch L1.
   `inspect shield <raider>` shows the `PORT` region hit and collapsed. Armour is not a
   component, so check the struck cell with `execute if block <cell> minecraft:air`.
8. **Return fire and repair.** `fire <raider> <its launcher> <resolute>` is the return fire. The forward
   run goes to a network with no generation, and a starboard thruster reports `POWER_STARVED`. Compare
   `inspect component <resolute> voidcraft:power/conduit` before and after to find the conduit that
   was destroyed. With the splicer and a conduit in hand, right-click that cell.
9. **Finish the fight.** Fire and launch again until
   `inspect component <raider> voidcraft:power/generator` shows a core gone and `inspect power
   <raider>` shows every network at `load=0W`.

## One-command combat scenarios

`/voidcraftdev scenario dogfight` (or `ambush`, `damage-control`, `shield-stress`) does everything the Issue #171
walkthrough above does by hand — arena, ships, fitting, reactor caps, claims, crews, camera — and
then fights, from one command, with nothing edited on disk. The player guide is
[`docs/quick-combat-scenarios.md`](quick-combat-scenarios.md), which also lists exactly what is
production and what is substituted; the design is
[ADR-0058](decisions/0058-one-command-combat-scenarios.md).

`scripts/combat-scenarios-live.sh <dogfight|ambush|damage-control> [--stop-restart]` is its live
check: a dedicated server and a development client under Xvfb, where the client types the one
command and then only watches. It records `build/reports/combat-scenarios/<name>/<name>.mp4` beside
the server and client logs. It then checks, from the server's own log, that exactly one start came
from the player and that the scenario completed. With `--stop-restart` it also stops the scenario,
starts it again from the same server and stops it again, and checks that both runs completed, both
stops reported a complete cleanup with no problem, `ship list` found no ship after either stop, and
`forceload query` found no forced chunk. It exits non-zero if any check fails. The client-side
witness it copies in (`verification/combat-scenarios/ScenarioWitness.java.txt`) only types commands
and counts frames and bytes; it is restored on exit. Do not run another Gradle build while it runs:
the server loads classes lazily from `build/classes`, and a build that recompiles them under it hands
the server a stale scenario catalog and then a `NoClassDefFoundError`, which a player's command
reports as nothing at all. The script refuses to start while one is running, or while any other
development server from this checkout is up.

`COMBAT_SCENARIOS_SERVER_ARGS` is appended, word by word, to the script's `./gradlew runServer` line,
and recorded as `SERVER_ARGS` in `state.txt`: `COMBAT_SCENARIOS_SERVER_ARGS=-Dvoidcraft.bridgeDiagnostics=true
scripts/combat-scenarios-live.sh tow` reruns the tow with every station command the pipeline refuses
logged at INFO. Only the properties `gradle/runtime-checks.gradle` forwards by name reach the game JVM
(`voidcraft.devCommands`, `voidcraft.bridgeDiagnostics`, `voidcraft.scenario.buildMutationsPerTick`,
`voidcraft.scenario.buildMillisPerTick`, `voidcraft.scenario.keepWholeArena`, `voidcraft.runJfr`, `voidcraft.runHeap`).

**Measuring the server's tick.** `-Dvoidcraft.runJfr=<name>.jfr` starts a flight recording when the game JVM starts
(written to `run/` when it exits, with `-XX:+DebugNonSafepoints`, so a sample inside an inlined method is put on that
method). Start it this way rather than attaching `jcmd JFR.start` to a running server: an attach redefines classes (a
122 ms pause on the shared machine) and the JIT then recompiles for seconds, inside whatever is being measured.
`-Dvoidcraft.slowTickLog=<ms>` logs, on `voidcraft/slow-tick`, every whole tick longer than that many ms with its
phases, which add up to it: `voidcraft-start`, `before-levels`, each level's own tick by dimension, `after-levels` and
`voidcraft-end`, with the server thread's processor time and the garbage collection inside it
(`slow tick 1234: 57.0 ms (cpu 41.0, gc 3) voidcraft-start 1.5, ...`). A save inside the tick (the autosave every
6,000 ticks) splits `after-levels` into its parts (`SavePhases`, `voidcraft.save-phases.mixins.json`): `save-players`,
then for each level `save-data <dim>` (its `SavedData`, Valkyrien Skies' ship data among them), `save-chunks <dim>`
and `save-entities <dim>`, then `save-level-dat`, and what is left before `voidcraft-end` is `after-save`.
`-Dvoidcraft.runGcLog=<name>.log` writes a G1
log beside it. `-Dvoidcraft.vs.worldResidency=false` (ADR-0030) is forwarded too, for a before-and-after run.

**`-Dvoidcraft.spawnCheck=on|verify|off`** (forwarded to `runServer`) decides how vanilla's "is a player close
enough for spawning" check is answered for a chunk (`SpawnCheckShortcut`, `ChunkMapSpawnCheckMixin`). Valkyrien
Skies wraps that check so that every one of the many chunks round a big hull converts its position through the ship
lookup, every tick. `on` (the default) answers the two cases that conversion cannot change without it: a chunk
outside the shipyard is asked by the public `getPlayersCloseForSpawning`, which runs the same three questions
without the wrapper, and a shipyard chunk of a loaded ship is answered yes, as Valkyrien Skies' own return handler
does. Every other chunk is left to the method. If any other mod's mixin acts on either check, the shortcut stays off for
the run and logs `spawn check shortcut off: other handlers act on ...` with their names, since answering at the head
would skip them; otherwise it logs `spawn check shortcut on: N mixins on ChunkMap ...` once. `verify` answers both ways, returns the method's answer, warns on
each difference and logs `spawn check verified N chunks, M differed` every 100,000; `off` leaves the method alone.
`SpawnCheckShortcutContractTest` fails when either method or Valkyrien Skies' handlers on it change.

**`-Dvoidcraft.scenario.keepWholeArena=true`** keeps a fleet's (and the Cosco sandbox's) whole surveyed arena
force-loaded for the run, as before ADR-0097. Without it, once every ship stands, the run keeps loaded only the
ground its ships stand on: every pad and drydock pylon it laid, a chunk each side. The server log says which
(`arena narrowed from N chunks to M`, or `arena kept whole`). Use it to measure the narrowing against the old
behaviour, or to tell a ship that falls where the arena was released from one that falls for another reason.
`verification/fleet-cosco/capture.sh` passes it with `FLEET_COSCO_WHOLE_ARENA=1`, and takes the client's render
distance from `FLEET_COSCO_RENDER`. A `scenario tow` step, or any scenario's Helm burn, that times
out waiting on a press already names that press's drain answer in its failure line, with or without the
flag (`ScriptedCrew.drainReport`).

## Shield balance profiles (`-Dvoidcraft.shieldTuning`)

A server's shield balance is `standard` unless it starts with `-Dvoidcraft.shieldTuning=issue21`.
The startup log names the profile it chose (`Shield tuning profile 'standard': 1000 watt-ticks ...`); an unknown name is
logged as a warning and `standard` is used.

| Profile | Per emitter | Recharge | For |
|---|---:|---:|---|
| `standard` | 1000 watt-ticks | 4 W | play: a face absorbs several beam shots or a torpedo, and sustained fire drains it |
| `issue21` | 96 watt-ticks | 8 W | Issue #31's canonical cascade, which was designed against a face any hit defeats |

`scripts/torpedo-cascade-smoke.sh` and `scripts/combat-scenario-smoke.sh` pass `issue21` so their
canonical hulls behave as they were designed; nothing else needs it. See
[ADR-0063](decisions/0063-shield-balance-impact-localization-and-combat-presentation.md) D1.

`/voidcraftdev scenario shield-stress` is the quickest way to see the standard balance at work:
two beam gunboats drain, collapse and re-collapse a one-emitter face while a two-emitter face holds,
and every shot's chat line gives the absorbed energy and the face's charge against its capacity.
`scenario status` lists every face of every ship in the same terms. The run fails if the target's
hull is touched while every face is up.

## Spawning a ship beside you (`ship spawn`)

A freshly commissioned Endeavour or Endeavour 3 carries one Standard repair drone. Endeavour 2 carries one Capital.
Strake carries two Standards and Bastion carries six Capitals. At Damage Control, open **DRONES** to inspect the
fleet, the work board and the physical stores. With the developer commands enabled, operators can also inspect
a fitted ship with `/voidcraftdev drones <ship>`. The [Minecraft recordings](../verification/repair-drone-live/README.md)
show a full Endeavour repair, the barrel debit and redocking.

`/voidcraftdev ship spawn endeavour` builds the *Endeavour* next to you with the same steps
`scenario sandbox ship endeavour` builds her with, but on its own. Each spawn is a run of its own
(`ShipSpawnService`, numbered from 500,000 so its plans, seats and setup crew never meet a scenario's
or a hangar's), and nothing in it reads or changes the scenario manager. `drone` builds the sandbox's
shielded target drone instead, one beam turret and all. `tempest` builds the USS Tempest ([Issue #337](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/337),
[`uss-tempest.md`](uss-tempest.md)) by the sandbox's own steps (her plan off the server thread, her streamed
build, her topology settled, her interior doors put on automatic and her buses split) in an arena that holds her
alone. A spawned Tempest, like the sandbox's, is not let go after her build: her drydock clamps hold her level until
the first thrust is published for her (Issue #340), and her pylons stop four blocks short of her plating; `inspect
flight` reads `7 body: static=true` until then, which is the clamp and not a fault. Which builder a kind gets is an
exhaustive `switch` over `ShipSpawnService.Kind`, so a kind added without a
build does not compile; `ShipSpawnServiceTest.everyKindIsBuiltByItsOwnSteps` names the steps each kind is built by.

- **Where.** The sandbox's arena survey, with candidate sites 24, 96 and 320 blocks from you (ahead,
  either side, then behind, at each distance in turn). A site is refused if anything or any ship is in
  it. The farthest ring clears the USS Cosco abeam from anywhere aboard her, so a spawn from her
  bridge lands beside her, not in her. The pad goes one block above the highest ground under the site,
  as a scenario's does. Where there is no block at all under a site (open void: `voidcraft:space` after
  `/voidcraftdev space go`, and equally a void superflat or the End's outer void), the pad floats level with
  your feet instead; a block anywhere under the site still counts as ground and the pad goes above it. In
  `voidcraft:space` a site is also refused when a rock, station or wreck of the space content reaches into it,
  realized or not (a heightmap reads one not yet realized as empty sky, and realizing it later would build it
  through the ship), and when that content could not all be read. Before this, every site in
  space was refused as having "no ground under it", so `ship spawn` (and `scenario sandbox`) built nothing there. The Tempest's arena is her silhouette's bounds with a 24-block margin (a spawn needs
  no line off her bow for a drone), so a Tempest spawn needs about 180 × 310 blocks of clear ground.
- **What she is.** Every bridge console bound and free, her warp cores capped at 450 W by a setup
  engineer who then stands down (#241), and her starboard airlock cycled for whoever typed the command
  as they walk up to it, as the sandbox's keeper does.
- **Limits.** One build at a time, and at most six spawned ships standing. A spawned ship keeps her
  site's chunks, her pad and her shipyard force-load until `ship despawn`, the server stopping, or the
  ship being deleted some other way (Valkyrien Skies' `/vs delete`, say). Then the rest is given back
  within a second, and the player who spawned her is told.
- **Not here.** Spawning a ship *inside* another ship. Valkyrien Skies 2.4.11 has no ship-in-ship
  parenting, and a hull built inside another's volume is Issue #40's problem, not this command's.

The in-process proof is `ShipSpawnServiceTest`. It spawns an Endeavour while `scenario sandbox`
runs and shows the sandbox's run and ships untouched. It then despawns her and shows her ship, pad and
chunks given back, a lost drone cleaned up, and a failed survey leaving nothing behind.

## Far hulls and distant ground (`farhull`, `terrain`)

Issues #999 and #1002, [ADR-0182](decisions/0182-far-hulls-and-served-distant-ground.md),
[`far-hulls.md`](far-hulls.md).

- `/voidcraftdev farhull` prints the server's far-hull service: on or off, the range rule, every viewer with the
  hulls they are sent, bytes sent and refused, and one line a ship (active or dormant, revision, quads and bytes per
  level, how many players are sent her, whether she is stealthed). `breach=` on the first line, and one `break-in`
  line a player, are ADR-0187's: the players sent a slipstream break-in's ships from the corridor, how many, and the
  levels still queued for them.
- `/voidcraftdev farhull gallery` spawns, in front of you in this dimension, an Endeavour at 1 km, a Tempest at 3 km,
  an Endeavour at 4 km, the Cosco at 8 km and a Tempest at 10 km, each by `ship spawn`. `farhull gallery space` does
  so only in `voidcraft:space`. A spawn whose ground is not ready is retried every second for ten minutes. Despawn them
  with `ship despawn all`. The Cosco and the Tempests are held on their drydock clamps until the first thrust is
  published for them ([`far-hulls.md`](far-hulls.md), "Limits"). When every ship has stood or failed the server log
  says `far-ship gallery: done, 5 of 5 stand`, naming any that failed.
- `/voidcraftdev terrain` prints the distant-ground server: viewers, their dimension and radius, pages built, sent,
  cached and refused, chunk reads and unknown columns.
- Client side, no permission: `/voidcraftfar` (one line a hull: owner, level, levels held, bytes, age),
  `/voidcraftfar terrain` and `/voidcraftfar distance <km>`.

## Copying a ship (`ship select`, `ship copy`)

```
/voidcraftdev ship spawn halcyon          # 1. spawn one (or assemble any ship at all)
  ...place a phaser, armour, a reactor; break plating; turn a thruster...
/voidcraftdev ship select here            # 2. stand on her; or: ship select <id>
/voidcraftdev ship copy                   # 3. an identical, independent ship appears beside her
/voidcraftdev ship copy <id>              #    or copy by id without selecting
```

`ship copy` reads the ship **as she stands now**, not her blueprint: any ship Valkyrien Skies holds in the
Voidcraft ship directory can be copied, including one a hand-placed `/setblock` rewrote, and the copy is an
ordinary spawn (`ShipSpawnService`, the same run numbers, the same limit of six standing ships, one build at a
time). `ship spawned` lists it as `Copy of ship#N`; `ship despawn` takes it away with its pad and every chunk
its build and its scan held. The pieces, in order, are the existing spawn machinery with a scan in front:

1. **Scan** (`ShipScan`, step `copy-scan`). The source's blocks are read through the Ship API's `readSection`
   (or, for a block port that cannot, `sampleRegion` a 16-cube at a time) at most 32 sections and 5 ms a server
   tick, into a `ShipSnapshot` of occupied sections. Her shipyard chunks are force-loaded a strip a tick
   in the background and waited for (`ScenarioBuild.ChunkLoad`, the survey's own loader); a section the port still
   refuses as `REGION_NOT_RESIDENT` is waited for, never guessed at, and the step's watchdog names how far it got
   if it never arrives. If she is edited while a scan spans several ticks the scan starts over (up to three times):
   it notices a block *added or removed* (her extent grows, or the Ship API's exact block count, which it has
   for ships up to 512 sections, disagrees), but not a block *replaced* in place. The source is only read.
2. **Survey, pad, build.** The arena is sought beside the **source**, not beside you: from the middle of her
   world box, at rings 16 blocks clear of it and 72 and 296 blocks beyond that
   (`ShipCopySite`), sized for the copy's own hull, with the survey's usual refusals (anything or any ship in
   a site, no ground, a roof). The point is measured when the command is typed and again when the scan ends, so a
   ship that flew on while she was read is surveyed where she is. You are not the survey's exception, as the player
   who spawns a ship is: you may be standing where the copy would be built, and are counted as anything else is. In
   open void (`voidcraft:space`) the pad floats level with her lowest corner.
   The copy is then assembled on a 7×7 plate and streamed in a section at a time by
   `ScenarioBuild.streamedShip`, within the build's mutation budget (`-Dvoidcraft.scenario.buildMutationsPerTick`),
   lowest block on the plate's layer. Production discovery authors every component, console, array and engine from
   the blocks, exactly as for a ship a player built, and the atmosphere's arrival hold applies.
3. **Clear the plate.** The assembler's stone plate stays in the copy only where the source had a block;
   the rest is removed, so the copy holds exactly as many blocks as the source did.
4. **Settle and check.** Discovery must be idle with the same components found for six ticks. Where the Ship API
   can count the new ship's blocks (up to 512 sections; each count costs the tick thread tens of milliseconds, and is
   asked three times: at the scan's start, at its end, and here) the count must equal what was scanned, or the copy fails
   by name; for a larger ship the beat says the count was not checked back. The beat then names the source's
   component count and the copy's, for you to compare (they can legitimately differ: a fixture-installed
   component has no block).

**What crosses and what does not.** Block type, facing and state properties
([ADR-0144](decisions/0144-block-state-properties-across-the-ship-api.md)): a stair keeps its half and shape, a log
its axis, a Conn seat its `flight_style` and `flight_comparison`. The properties only Voidcraft's simulation
paints on its own blocks (`open` on breakers and doors, `heat` on reactor cores, `load` on conduits, `alert_level` on
consoles and chairs) are *not* copied: the new ship's components project their own. A vanilla block that rewrites
its own state as it is placed (a hopper's `enabled`, redstone dust's `power`) comes out as the world makes it, not as the
source held it: the commit accepts a block of the same type and facing when properties were named, where it still
refuses any other difference. A block port that can only be read a cell at a time carries types and facings but no
state properties, and the scan's beat says so. Not copied at all: component
ids and keys, reactor output and mode, shield charge and focus, power and atmosphere state, magazines and any
inventory, crews, station sessions and leases, the autopilot, locks, damage history, a ship's name, and anything
held by a block entity beyond its block state. The new ship is a new Valkyrien Skies body with its own ship id.

**Where and how she stands.** Her blocks are the source's, in the source's own ship-local axes, but she is built
unturned like every spawn: her world heading is a fresh ship's, not the source's. The pad is her footprint plus a
two-block margin while that is 4,096 cells or fewer. A larger footprint gets a keel strip 13 wide under her middle
along her longer axis, as the Cosco's pad is, of at most about 8,200 cells: the stage lays a pad in one tick and
refuses one over 16,384 cells, and the fake stage `ShipCopyIntegrationTest` runs against refuses it too. Once she is
built, checked and let go, the scan's snapshot is dropped, so a standing copy keeps no copy of what she was read from.

**Limits and refusals.** Refused by name: no such ship or one not usable (`ship#N is not usable: SHIP_UNKNOWN`),
a ship whose blocks are not resident at the command (stand near her so her chunks load), a spawned ship still being
built, another spawn still building, six spawned ships already standing, a server whose match holds it. Failing
mid-build (the source deleted, no clear ground, an edit that will not hold still, a hull over 250,000 sections of
extent, 16,384 occupied sections, 1,536 blocks across or 315 tall) cancels the run and gives back every pad, chunk and
ship it took, and tells the player who asked.

`ShipCopyIntegrationTest` is the in-process proof: a Halcyon is spawned and then cut about (a phaser, armour and an
upside-down waterlogged stair added; plating and a phaser removed; plating changed; her Conn seat set to another
flight style while wearing an alert), her reactors scrammed, and the copy is compared to her block for block through
`readSection`, component for component, with the original untouched and the copy's reactors running. It also covers
a 20,000-block hull read within the per-tick bound, chunks that go missing mid-scan, a source deleted mid-scan, no
room to build, a copy of a copy, and the refusals. `CopiedHullTest`, `CopiedBlockStateTest`, `BlockPropertiesTest`,
`VsBlockPropertiesTest` (against real Minecraft block states) and `DevCommandsShipCopyTest` (the commands and their
permission gate) cover the pieces.

## Sending a ship to space and back (`ship space`, `ship overworld`)

Issue #745. For testing in `voidcraft:space` something you built or changed on a ship somewhere else: stand on her and
type `/voidcraftdev ship space here`, or from the console `/voidcraftdev ship space <id> [<x> <y> <z>]`.

**What happens.**

1. The ship is checked and the players aboard are counted. A player counts as aboard inside her block extent, within a
   block's margin to each side and below, and up to four blocks above her top, as for a planet transfer.
2. The adapter fences her, exactly as a planet transfer does (`RECONCILING`, a new epoch, held from the ordinary
   lifecycle). It then moves her with the transfer's own native route: `vs teleport`, run with the space level as its
   source, which changes her dimension. She keeps her rotation and arrives at rest. Her chunks in space are held loaded
   while she is on her way, up to 1,024 chunks.
3. Once the engine holds her in space and her indexes are ready, she is `ACTIVE` again with the same ship id. Each
   player still online is then put back at the point of her deck they stood on, by the planet transfer's placement
   (`ShipCrewCarrier`): their drag state is forgotten and they are put down at rest. Until then they are left where
   they were, so expect a tick or two of falling.
4. If she has not reached space after 200 ticks, she is resumed `ACTIVE` wherever the engine holds her, and her crew are
   left where they are. `ship space status` says which of these happened. The server log says it too, on
   `voidcraft/dev-relocation`, which also logs every send.

**Where.** By default her hull's box starts at (150,000.5, 128.5, 3,000.5), in front of the Cradle. Each later default
send this run starts 64 m past the last one along +x, so ships sent one after another do not land in each other. With
`<x> <y> <z>`, her world anchor goes exactly there (relative `~` coordinates read from where you stand, as for `/tp`).

**Bringing her back.** `/voidcraftdev ship overworld here` (standing on her in space) or `ship overworld <id>` brings
her, with the players aboard, to the Overworld by the same move. With no point she returns to the world anchor she had
when `ship space` took her from the Overworld this run; that is remembered only until the server stops, so after a
restart, or for a ship that reached space some other way, name the point: `ship overworld <id> <x> <y> <z>`. The place
she left was clear when she left it; nothing checks that it still is.

**Refused, by name, before anything moves:**
- `here` from the console;
- a ship that is not `ACTIVE`, is held by a planet transfer or another relocation, or is already in the destination;
- `ship overworld` with no point for a ship `ship space` did not send this run;
- a match ship;
- a hull that would leave the destination's height band (space: y -384 to 639) or cross its world border;
- more than 16 players aboard, or a player aboard who is seated (stand up first);
- a hull covering more than 1,024 chunks at the destination;
- a second send while one is still on its way.

Other entities aboard (mobs, item frames, a seat entity) stay behind, and the reply says how many.

Space is vacuum: a survival player on an open deck, or in a hull with no air, suffocates there as anywhere else in
`voidcraft:space` (`death.attack.voidcraft.vacuum`). Test in creative, wear a suit, or send a pressurised hull. While she
crosses, Valkyrien Skies logs a burst of `Received physics frame update for ship with ShipId: N, but a ship with this
ShipId does not exist!` warnings for her old body; they stop once she is rebuilt in space.

**What it does not do.** It is not a gameplay movement path. It keeps no journal, so a move a crash or a stop interrupts
is not recovered: the fence is held in memory only, and on the next boot she is found wherever the engine saved her. It does not clear the destination: the default arrival is open space,
but a named point inside the build band can put her in a rock or a station. Within a dimension, fly her or `/vs teleport`
her.

## Soaking a capital hull's block-change queue (`CAPITAL_SOAK_CYCLES`)

Valkyrien Skies keeps a queue of block changes on every ship's drag controller and empties it only while the
controller is enabled, which ADR-0082 turns off for a capital hull. Since [Issue #338](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/338)
(ADR-0082 Amendment 2) the VS adapter empties it itself, up to 32,768 events or 2 ms a tick per ship, and only once
the engine's own step has returned (the physics callback has fired four times since the disable). Nothing here is a
`/voidcraftdev` command; it is a mode of the script that measures a capital hull on a headless dedicated server:

```bash
CAPITAL_GRADLE_OPTS=--offline CAPITAL_HEAP=4G CAPITAL_SOAK_CYCLES=240 CAPITAL_DRAG_QUEUE=off \
    scripts/capital-hull-server-compare.sh tempest sandbox      # the behaviour before Amendment 2
CAPITAL_GRADLE_OPTS=--offline CAPITAL_HEAP=4G CAPITAL_SOAK_CYCLES=240 CAPITAL_DRAG_QUEUE=on \
    scripts/capital-hull-server-compare.sh tempest sandbox      # with the drain
```

After the ship idles, the console places and breaks a 12-cell cube of `voidcraft:capital_hull_plate` with `/fill`
in the empty corner of the hull's voxel bound (1,728 block changes each way), `CAPITAL_SOAK_CYCLES` times, reading
the corner's shipyard cells from the frame the engine reports. Every `CAPITAL_SOAK_SEGMENT` cycles (40) it asks the
sampler for `jcmd GC.class_histogram`, which counts the live `Ef` objects (one per queued event) after a forced full
collection, and for the heap that survives it. Each segment is its own tick window (`soak-1`, `soak-2`, ...).
`summary.txt` then shows, per sample, the blocks changed so far (summed from the server's own `/fill` replies), the
events queued, their size and the live set; the thread CPU and the execution samples inside the drag controller's
`physTick` over the whole soak; and, with the drain on, the adapter's own once-a-minute line (events removed, the
most in one tick, the microseconds the passes took). The samples fail closed: a histogram that came back short,
Ef objects that do not account for the queue's nodes, an `off` arm whose queue did not grow by the blocks changed or an
`on` arm that ever held more than one pass's budget fail the run, and so does a crash of the engine's physics thread.
`-Dvoidcraft.capitalDragQueue=off` (or `false`; `on` and `true` are the default, anything else is logged and leaves the
drain on) is the switch behind `CAPITAL_DRAG_QUEUE=off`; a server has no reason to set it.
`verification/issue-338-drag-queue/drain-cost.sh` is the in-process harness that costs the alternative, turning the
controller back on to drain it (`HEAVY_LOCK=<file>` makes it hold a lock file for the run, for a shared machine).
Results: [`uss-tempest.md`](uss-tempest.md) ("The
disabled controller's queue").

## Flying the Endeavour by hand (`scenario sandbox`)

`/voidcraftdev scenario sandbox` builds the *Endeavour* beside you with nobody aboard and a shielded
target drone 90 m off her bow, and leaves the arena unguarded, so everything below is done with
your own hands. [`docs/quick-combat-scenarios.md`](quick-combat-scenarios.md) ("Sandbox — the
Endeavour") has the deck plan; this is the walkthrough.

1. Type `/voidcraftdev scenario sandbox`. Wait for `Endeavour is yours. Board through the starboard
   airlock at x y z` — about ten seconds on a warm world — and fly there.
2. **Board.** Walk up the two steps to the outer door on her starboard side. The lock cycles for you
   (`Airlock: cycling to the exterior for you`): a few seconds of pumping, then the door opens for
   five seconds. Step in; it cycles you through (`... to the interior for you`) and the inner door
   opens. If it does not, `/voidcraftdev inspect airlock <ship>` says why, and the briefing's
   `/voidcraftdev airlock cycle <ship> <controller> interior` does it by hand.
3. **Bridge.** Forward through the midships doorway. Right-click any console: it opens and takes its
   lease for you — nobody else is seated anywhere. If a console says `NO_CONTROL_LEASE`, someone
   else holds it; in a sandbox that is only another player.
4. **Helm** (forward left): press Forward, count three seconds, press All Stop. She slides along her
   ice pad. `/voidcraftdev inspect flight <ship>` shows the chain if she will not.
5. **Tactical** (forward right): Next Target designates the drone once her arrays have it (Science
   shows the contact); Fire discharges the nose beam turret straight ahead. The drone's face absorbs
   several shots — blue lattice where each landed — then collapses red and the next shots reach its
   armour. The main viewscreen shows it from the nose camera. Torpedoes arm after about 150 m, so
   back her off with Helm before pressing Launch. `Shields: BLUE ▸`, at the right end of the
   title row, sets her own shield colour — blue, green, amber, violet, round again — for everyone
   who sees her; step 7 shows it when the drone's beam lights her bubble
   ([ADR-0063 D13](decisions/0063-shield-balance-impact-localization-and-combat-presentation.md)).
6. **Engineering** (port, and aft by the warp core): Target − / + moves the cores' output
   target. Raise it far enough and the cores overheat and SCRAM (#241), which Restart recovers.
   The shield-allocation rows move power between faces.
7. **Damage control.** Make the drone shoot back: `/voidcraftdev fire <drone> <mount>` (the briefing
   prints both ids). Its beam meets her forward shield first; keep firing and it reaches her hull,
   which Damage Control's console and `inspect component` then show.
8. `/voidcraftdev scenario stop` removes both ships, their pads and force-loads and the damage
   claims, and puts your game mode back.

`verification/sandbox-tour/capture.sh` does steps 1–6 from a real development client and
screenshots each console as it opens; its README lists what the frames prove.

## Slow motion (`timescale`)

```
/voidcraftdev timescale 0.25
/voidcraftdev scenario dogfight
...
/voidcraftdev timescale 1
```

`timescale <scale>` slows **Voidcraft's simulation**, not the server. Every server tick still runs:
players move, Creative and spectator flight, chat, commands, chunk loading, vanilla mobs and
redstone all run at normal speed. What changes is that Voidcraft's whole tick pipeline — lifecycle,
physics ingest, structure events, station commands, the scenario's scripted crews, power and
thermal, shields, weapons and launchers, sensors and locks, projectiles, point defence, damage,
decompression, hazards, repairs, alerts, replication and the actuator frame — runs only on the
server ticks a deterministic accumulator admits: every second tick at `0.5`, every fourth at
`0.25`, every tenth at `0.1`. Because the *whole* pipeline is gated, one Voidcraft tick is still
one Voidcraft tick to every system in it: a weapon's cooldown, a shield's recharge, a torpedo's
flight, a repair's duration, a lease's timeout and a scenario step's watchdog all count the same
Voidcraft ticks as at 1.0, and a scenario's `t+` times and `status` elapsed time are in Voidcraft
time. Nothing is special-cased for slow motion; the production systems decide every hit, collapse,
failure and repair exactly as they do at 1.0.

**What it does not slow: Valkyrien Skies hull motion.** Valkyrien Skies integrates every ship on
its own physics thread in real time, and 2.4.11 has no setting to slow it. Voidcraft does not scale
the forces it hands over, because gravity and ground contact are applied at full strength and a
scaled thrust would drop a hovering hull. Instead the physics thread keeps applying the last
actuator frame until the next step publishes another (the mailbox's ordinary contract), so a helm
command held for N Voidcraft ticks pushes the hull for N / scale server ticks: at 0.25 a burn moves
the ship further, and a moving ship keeps moving at its real speed. The helm's damping and heading
assists stay stable down to 0.1 (a 0.5 s sample period against combined damping of at most 1.3 s⁻¹
linear and 1.8 s⁻¹ angular; heading hold alone, 1.5 s⁻², is stable but lightly damped there). So a
fight whose outcome depends on where a hull ends up can play out differently when slowed — it can
take a different number of finishing volleys — while still being decided by the production systems
(`TimescaleScenarioIntegrationTest` fights it at 0.25 and 0.1 with real-time hull motion and requires
the same `Raider DISABLED` verdict). With hull motion held to the step it is the 1.0 fight exactly,
beat for beat.

Other things worth knowing:

- Torpedoes and other guided rounds are drawn in slow motion too: the server tells each client
  the scale (`voidcraft:simulation_timescale`), and the client's projectile clock — which a
  round's interpolation, extrapolation, trail, launch flash and impact sequence all count in —
  slows with it, so a round moves steadily between its now less frequent snapshots instead of
  racing ahead and snapping back. Everything else a client draws from an authoritative event —
  beam fades, shield flashes, hull sparks, plume flicker, sounds — plays at normal speed; the
  events simply arrive further apart. Replication runs on Voidcraft steps, so readouts refresh
  less often, and a contact's age on the Tactical console can read high between Science reports
  because its client-side part still counts real client ticks.
- A console press between steps is stamped with the tick the next step will run at, exactly as
  between two ticks at 1.0, and drained on that step. The Voidcraft tick number trails the
  server's tick by the ticks skipped; it never goes backwards and never jumps when you return to
  1.0, so nothing expires early.
- Per-tick command budgets (the station bus's submissions per tick, the helm's) are per Voidcraft
  tick, so while slowed a console accepts proportionally fewer presses per real second. Only a very
  fast clicker will meet `RATE_LIMITED`.
- A scenario's camera cuts still move its observer; they just come less often.
- The scale is not saved. A restart, or a new world in the same client, is 1.0.

`COMBAT_SCENARIOS_TIMESCALE=0.25 scripts/combat-scenarios-live.sh dogfight --stop-restart` is the
live check: the console slows the simulation before the player's command, records the wall-clock
seconds to the outcome (`DURATION_1`), returns to 1.0 without a restart, and fights the second run
at normal speed (`DURATION_2`). The design and measurements are
[ADR-0059](decisions/0059-developer-simulation-timescale.md).

## Ships launched by a stalled server (`stall`, `-Dvoidcraft.flightTrace`)

Issue #599 ([ADR-0167](decisions/0167-actuator-frames-expire-on-a-stalled-server.md)). Valkyrien Skies steps ships on
its own physics thread, which its default configuration does not tie to the server thread, so a server stall does not
stop a ship. Before ADR-0167 the physics thread went on applying the last actuator frame for as long as the stall
lasted; now a frame is applied in full for at most 15 physics steps, then holds her weight and brakes her spin (never
with more force or torque than that frame gave) until the game thread publishes again, and each such expiry is logged at WARN (`Issue #599: actuator frame v… was not replaced for … ms`).
`-Dvoidcraft.actuatorFrameSteps=<n>` sets the limit, and `0` restores the old unbounded hold for a before-and-after.

Two developer instruments come with it:

- `-Dvoidcraft.flightTrace=true` (forwarded by `runServer`) turns on `VsFlightRecorder`, a three-second history of
  every physics step per ship. Each step's *residual* is the velocity change that neither Voidcraft's applied force,
  gravity nor Valkyrien Skies' own drag and lift (read from the ship's drag controller) explains: contact and solver
  alone. A step whose residual passes `-Dvoidcraft.flightTrace.residual` (m/s, default 2), a speed past
  `...speed` (default 150), a frame older than 500 ms (`cause=stale`) or a pose held while the engine reports
  velocity (`cause=held`, Valkyrien Skies' load freeze) writes a `FLIGHTTRACE INCIDENT` block on
  `voidcraft/flight-trace`, and every ship gets a `FLIGHTTRACE SUMMARY` line every 20 s. A hull at rest on the ground
  reads 0.1667 m/s a step: the ground carrying gravity's g·dt.
- `/voidcraftdev stall <ms>` (above) stalls the server at a chosen moment.

`scripts/ship-launch-repro.sh` flies hulls on a dedicated server with the recorder on
(`LAUNCH_MODE`): `programme` (climb, cruise, land, scrape, tilt into the ground, a free fall), `soak` (several hulls
together for `LAUNCH_SOAK_MIN` minutes of seeded random maneuvers with ENGAGE ALL), `stall` (a stall as Up is pressed,
hovering, flying forward, on the ground and falling), `fire` (a second hull attacks a hovering or grounded
target), `ram` (stern impacts), and `owner` (the Tempest pitches down before an 18 s stall).
`scripts/ship-launch-judge.py` reads the server output. See
[`verification/issue-599-ship-launch/`](../verification/issue-599-ship-launch/README.md) for the measured runs.

## Recording how a ship flies (`scripts/ship-flight-baseline.py`)

`python3 scripts/ship-flight-baseline.py fly` spawns ships on a headless dedicated server, flies each through one fixed
programme with `/voidcraftdev helm`, and keeps every `inspect flight` sample. `write` turns the samples into one JSON
file a ship: mass, blocks, engines, acceleration each way, speed, how soon a push acts and how far off its course, turn
rates, how she holds still and how she stops, with units, every run and tolerances worked out from how much the runs
scatter. `python3 scripts/ship-flight-compare.py <baseline> <recording>` says `MATCH` or lists what differs, and refuses
a recording that was flown on other code than this checkout's commit (`--any-code` judges it all the same).

The recordings of today's engine are in
[`verification/ship-engine/flight-baseline/`](../verification/ship-engine/flight-baseline/README.md), with how each
number is worked out, what a comparison can and cannot find, and the limits. To see whether a change alters how ships
fly, commit it, record into a new folder and compare the two:

```bash
NEW=build/ship-flight/new
python3 scripts/ship-flight-baseline.py fly --ships endeavour halcyon --runs 1 --out $NEW
python3 scripts/ship-flight-baseline.py write --out $NEW --scatter verification/ship-engine/flight-baseline
python3 scripts/ship-flight-compare.py verification/ship-engine/flight-baseline $NEW --ships endeavour halcyon
```

## Navigation (`nav`)

Issue #42's destinations, charts and routes ([ADR-0169](decisions/0169-navigation-destinations-routes-and-helm-map.md)),
on the same `NavigationService` the Helm's star map and `nav.set_route` use. Behind the developer flag and permission
level 4.

| Command | What it does |
|---|---|
| `nav status` | catalog revision, destination, lane and system counts, refusals, charts and plans held, whether saving is on |
| `nav reload` | reads `data/voidcraft/navigation/charts.json` and `<world>/voidcraft/navigation-charts.json` again |
| `nav where <ship>` | the route origin the server holds for her: system and position, the body she is at, or a surface world |
| `nav route <ship> <destination> [fastest\|safest]` | plans both routes (or one) and prints every leg and the search's expansions |
| `nav plan <ship>` | her confirmed route, `CURRENT` or `STALE` with its reason, and what `RoutePlanBook.check` answers |
| `nav plan <ship> confirm <destination> [preference]` | confirms a route **without** the Helm lease (tests and live checks only) |
| `nav plan <ship> clear` | clears her route |
| `nav chart <ship> <key> <charted\|surveyed>` | raises her charts of one destination or lane |

A key without a namespace is read as `voidcraft:`; `here` as the ship is the ship you stand on. What each answer means is in [`navigation.md`](navigation.md).

## Warp (`warp`, `ship jump`)

Issue #43's warp drive ([ADR-0171](decisions/0171-warp-drive-state-machine-transit-and-hazards.md)), through the
same station pipeline a console uses: each order is a server seat's press at the ship's own Helm (or Engineering, for
CONFIRM), so the lease, role and every check still apply. Behind the developer flag and permission level 4.

| Command | What it does |
|---|---|
| `warp <1-7> [watch]`, `warp watch [<1-7>]` | the short form of `scenario warp ...`, through the same start: `warp 7` sends seven ships to warp, `watch` (before or after the number) watches from outside. A number alone, or with `watch`, is how many ships; a number followed by an order is a ship. 0, 8 and over are refused with one line, and a scenario already running is named with the command that stops it |
| `transwarp [<1-7>] [watch]`, `riptide [<1-7>] [watch]` | the same for `scenario transwarp ...` and `scenario riptide ...`; bare `transwarp` or `riptide` sends one ship |
| `warp stop`, `transwarp stop`, `riptide stop` | `scenario stop` |
| `warp`, `warp status` | every ship with a drive record: state, request, refusal, drop cause (bare `warp` is still the status, as before) |
| `warp <ship> inspect` | her record, leg, field, heat, transit, journal, drive facts and the arming checklist with each check's words |
| `warp <ship> arm\|confirm\|engage\|abort\|resume\|return` | that order, as the Helm (CONFIRM as Engineering when she has one) |
| `warp <ship> normal\|transwarp\|riptide` | the way she goes, as the Helm; Transwarp and Riptide need a working core of their own (ADR-0185) |
| `warp factor <1-9>`, `warp <ship> factor <1-9>` | her warp factor, as the Helm, for the ship you stand aboard (or the one named; from the console, name the ship); refused above the top of her lowest coil class or her core's class. In a group she goes at the slowest ship's factor, and is refused one above it. `inspect`'s `factor:` line shows it, her top, the drive and both cores |
| `warp <ship> trip <1-100>` | [ADR-0194](decisions/0194-the-second-galaxy.md): her charge and transit as that share of their real length, for looking only (`WarpTripScale`). 100 is the real length again. Not saved: a restart flies her at the real length, except that a transit already begun keeps the length it was given when she engaged. Logged as `WARP-TRIP ship=... percent=...`; `galaxy-crossing` sets 10 |
| `warp <ship> emergency` | ADR-0171 Amendment 5's emergency override, as the Captain when she has a Captain's console, else as the Helm; `warp <ship> inspect` shows an `emergency:` line (authorised, coils working, what blocks it, what it overrides) |
| `warp <ship> scan` | what her warp scanner read in its latest pass ([ADR-0186](decisions/0186-warp-scanners-wakes-and-intercept.md)): its class and status, each fitted scanner's cell, class and the `phase` its block shows (blind with its cause), every field by handle (bearing, elevation, range, and what her class reads of it), every wake, and the last INTERCEPT answer. `inspect` ends with the same lines. A stealth-hidden ship is left out, as it is from a crew she is hidden from |
| `warp <ship> intercept <handle>` | INTERCEPT the field `scan` names by that handle, as the Helm: refused `NO_WARP_READING`, `LANE_NOT_READ`, `ALREADY_THERE` or `NO_INTERCEPT_ROUTE` in words, else the fastest route to the end of her lane is confirmed and the drive arms; the server log line `WARP-INTERCEPT` and `scan` give both arrivals and the margin |
| `warp <ship> slipstream <handle> [behind\|above\|below]`, `warp <ship> slipstream cancel` | [ADR-0187](decisions/0187-slipstream-chase.md)'s SLIPSTREAM, as the Helm: chase the ship `scan` shows under that field or departed wake handle into her bubble, coming out on that side (behind if none). A drive at rest is armed for her lane first. Refused in words (`LANE_NOT_READ`, `NO_WARP_READING`, `BUSY`, `COOLDOWN`, `DISABLED`, or the arming's own refusal); later the catch fails by name (`NOT_FASTER`, `SHE_IS_FASTER`, `AHEAD_OF_HER`, `CATCH_TOO_LATE`, `BUBBLE_FULL`), told to her crew. `cancel` is refused `TOO_LATE` once the break-in is in hand. The server log lines are `WARP-SLIPSTREAM` (the order and its answer, a refusal in her crew's words), `WARP-CHASE` (each break-in group and its tear tick, each failure in words), `WARP-BREACH` (each cue), `WARP-JOIN` (the move). `warp <ship> inspect`'s `chase:` line says what a chase holds of her: her pursuit and why it failed, whether CLOSING was told, the break-in kept for the far hulls, the bubble she rides, a held join move, and who pursues her. Inside the bubble (ADR-0187 D6, D14, D15): `WARP-FLY` (a guest let go after her break-in, then her distance from the host and speed every 5 s), `WARP-KEEPOUT` (a push out of another hull, newton seconds in the lane's axes), `WARP-EDGE` (past 1,500 m: she drops out alone, `LEFT_BUBBLE`), `WARP-HELD` (a tractor, transport or a led guest's Helm press refused, in her crew's words) |
| `warp <ship> hazard <turbulence\|drag\|interdiction\|disclose> [magnitude]` | fires a hazard now, while she is in transit; turbulence is warned of now and strikes 2.4 s later, as one on her lane does |
| `warp turbulence`, `warp <ship> turbulence [magnitude]` | turbulence ahead of the ship you stand aboard (or the one named), in transit: warned of now, three blows, through 10 s later, 15% of her coils' limit in heat unless a magnitude (millionths) is named. Refused in one sentence when she is not in transit, is already in turbulence, or is too near her drop-out for it to be over 2 s before; from the console, name the ship |
| `ship jump <here\|id> x y z` | moves a ship within its dimension by the warp's own fenced native move (no journal) |

`here` is the ship you stand on. Tab completion offers the counts, `watch`, `stop` and `turbulence`. An order the command cannot
read is answered with the short form first, then the ship orders. A warp needs a confirmed route whose next leg is a warp leg (`nav plan <ship> confirm
<system>`). Fast transits for testing: `seconds_per_light_year` in `config/voidcraft-warp.properties`. What each
answer means is in [`warp.md`](warp.md).

## Planet transitions (`planet`)

Issue #39's staged space-to-surface transfer ([ADR-0163](decisions/0163-planet-orbit-and-surface-transitions.md)) and
Issue #41's production requests ([ADR-0170](decisions/0170-production-planet-handoff.md)). These commands are behind
the developer flag and permission level 4; a player asks with `/helm orbit` at a Helm console, and recovery of a
transfer a previous run left unresolved always runs.

| Command | What it does |
|---|---|
| `/voidcraftdev planet bind-earth` | Freezes Earth's binding in `<world>/voidcraft/planets/bindings.dat`: half-extent and atmosphere from Earth's drawn look, six 290 km Overworld face regions, the `+Y` chart centred on the world spawn snapped to a chunk. Idempotent; a changed spawn later moves nothing. |
| `/voidcraftdev planet park <ship> <face> <u> <v> <height> [vx vy vz [wx wy wz]]` | **Fixture.** In space, puts a hull at a chart address and height above Earth's face in Earth's frame *at this tick*, with the given pilot velocities in chart axes; on the Overworld leg, at that chart pose directly. Refused while anyone stands aboard; clear the deck first and `board` afterwards. Earth moves about 0.78 km/s through the space dimension, faster than a hull holds station: flying there is #41's. |
| `/voidcraftdev planet board <ship> <player> <dx> <dy> <dz>` | **Fixture.** Puts an online player aboard at a ship-local offset from the hull's model anchor (the plate's centre), by the same placement crew get after a transfer. A crewed hull is never moved by `park` (it refuses): a client standing aboard drags its own player by the teleport. |
| `/voidcraftdev planet approach <ship>` | Watches one hull through Earth's approach regions. Crossing 46,400 m above a face in space captures her (one native move to the Overworld, `64 + h` blocks up); climbing past 46,528 m on the Overworld leg releases her (one native move back to space at Earth's current pose). Region changes reach the crew on the action bar. A refused, cancelled or completed ascent ends the watch. |
| `/voidcraftdev planet where <ship>` | The hull's dimension, epoch and position, with its chart address (Overworld) or body-frame address and height (space). |
| `/voidcraftdev planet status` | The journal (generation, allocations, receipts, any active stage), the watch, the transfer in flight, the last measured costs, owed crew placements and the last dozen events. |
| `/voidcraftdev planet cancel` | Asks to cancel the transfer in flight; honoured only before the native move. |
| `/voidcraftdev planet request <ship> enter-orbit [<face> <u> <v>]` | Issue #41 ([ADR-0170](decisions/0170-production-planet-handoff.md) D1): the production request, for Earth. Opens a server seat at the ship's own Helm (the lowest-numbered station whose role may issue NAVIGATION; `NO_HELM_STATION` without one) and submits `voidcraft:nav.planet_transition`, so the pipeline, `PlanetTransitionHandler` and the runtime decide it as they decide a seated pilot's `/helm orbit enter`. Since [ADR-0181](decisions/0181-physical-planetary-approach.md) an accepted entry engages the INTERCEPT autopilot under that seat's lease and she is captured only when the body's capture line reaches her, at her own pose (refused `INCAPABLE` without the thrust, `OUT_OF_RANGE` with no window in five minutes). Each solve logs `PLANET-INTERCEPT ship= body= verdict= boundaryM= closingMps= relativeMps= etaS= accel= aim= flying= at= speedMps= bodyAt=`, and `planet status` lists the approaches in hand. |
| `/voidcraftdev planet ahead <ship> <seconds> [<outside-metres>] [body=<earth\|luna\|mars>]` | **Fixture** ([ADR-0181](decisions/0181-physical-planetary-approach.md)). In space, sets a hull at rest where the body's centre will be in `<seconds>`, moved square to the body's motion until she is `<outside-metres>` (default 3,000) outside its capture line, at y 128.5. Left alone the body passes her by; with an orbit entry asked she must fly the rest. Refused with anyone aboard (clear the deck and `board` afterwards), outside space, or while a transfer is in flight. The reply names where she was set, the capture radius and where the body is now. `scripts/planet-intercept-live.py` starts every run with it. |
| `/voidcraftdev planet request <ship> leave-orbit` | The same, to be released into space from upper orbit (chart height at least 23,200 m). |
| `/voidcraftdev planet request <ship> cancel` | Withdraws her queued request, or cancels her transfer before its native move (`TOO_LATE` after it). |
| `/voidcraftdev planet compat <ship>` | Every `TransferCompatibility` participant (ADR-0170 D6) and how its state crosses for this ship: `KEYED`, `DERIVED`, or `BLOCKS_WHILE` with the reason it blocks now. The same as `/vcadmin planet compat <ship>`. |

Since Issue #41 a request is refused by name (`PlanetTransition.Refusal`: out of range, wrong region, stale epoch,
busy, destroyed, a match ship, crew limits, incompatible state, queue full, hull limit, obstructed and the rest), and
the crew's clients are told on `voidcraft:planet_transition`. Every answer is logged as `PLANET-REQUEST`, every record
sent as `PLANET-PROGRESS` (with its recipient count), and every non-player passenger placed as `PLANET-PASSENGER`.
`planet status` adds the switches (`config/voidcraft-planets.properties`), the queue and the last answers. A hull over
4,096 blocks or 16 occupied shipyard columns (ADR-0170 Amendment 1), a mounted non-player entity, or an arrival with no
clear candidate is refused before any engine call; a seated player is stood up, and other entities aboard cross with
her. Each transfer
logs `PLANET-MOTION`, `PLANET-EVIDENCE`, `PLANET-COST` and `PLANET-TICKS` lines on `voidcraft/planet`.
`-Dvoidcraft.planet.faultPause=<STAGE|SAVE_PARTIAL|SAVED>` (developer flag only) holds a transfer at that durable
point so a harness can kill the server there. `scripts/planet-transition-smoke.py` is the live acceptance, judged by
`scripts/planet-transition-judge.py`; see `verification/issue-39-planets/runtime/README.md`.

## Collision configuration (`collision config`)

| Command | What it does |
|---|---|
| `/voidcraftdev collision config` | Prints the effective `CollisionConfig` (Issue #660): the boot line, every gate with its owner issue, each dimension, the caps with their ceilings and the calibration, each marked `(default)`, `(file)` or the `-Dvoidcraft.collision` override. |
| `/voidcraftdev collision config reload` | Reads `config/voidcraft-collision.properties` again, logs the boot line, and prints the result. A bad file turns collisions off; it never turns them on. |

See [`collisions.md`](collisions.md) for the file format, the gates, the ceilings and the joule-to-EU boundary, and
`scripts/collision-config-smoke.sh` for the dedicated-server boot check.

## Reading a collision

Requires `-Dvoidcraft.devCommands=true` and permission level 4. The server console also has this permission.
`/voidcraftdev inspect collision <ship> [episode]` reads the retained server state without scanning the hull or
running the contact solve again. A numeric ship key works even after that ship has retired; `here` resolves the
ship the operator is standing on. The index lists the retained episode IDs. With no ID, the command selects an
open episode if present, otherwise the most recent closed episode for that ship.

Read in order: the last delivered A2 witness decision (#645, including refusals), the selected episode and its
state and pulse (#647), the witness and the A3 point velocities, normal, speeds and effective mass (#646), then
the physics and work ledgers. The physics line labels the ideal rebound and ideal dissipation separately from the
observed ledger; work's `error=0` means `generated = pending + reserved + consumed + released`. The conversion
line gives the current calibration version and any historical slice versions and EU; the patch rows are the
retained contact anchors. The selected witness names its own point and A cell, even if more anchors arrived than the
episode retained. The closing lines name the shield (#672), hull-field (#674) and material (#651) stages without their
results: `/voidcraftdev collision stats` prints what the kinetic shield and the ground crash did. Hull fields under
impact (#674) are not built.

At most 16 closed episodes are kept per ship, for at most 256 ships, and the witness-decision cache holds at most
1,024 ships. The command prints these caps and each episode's patch, slice and transition caps. Histories and
opening witnesses are in-memory diagnostics: after a restart a rehydrated episode can have a durable ledger but
no retained opening witness or solve. The last delivered witness is explicitly a discovery result, not a claim that
the episode book accepted it; its last book event is printed separately.

`/voidcraftdev collision stats [reset]` reports discovery counts, witness reasons, episode events, duplicate and
deferral counts, ledger mismatches, consumed joules since reset, and the current pending/reserved balances. The
1,200-server-tick window reports collision work in P1 registration and ingestion, P3 discovery and episode processing, and P10
episode persistence as time and as a share of the measured whole server tick; physics-thread capture is outside
that measurement. `reset` clears counters and timing, not collision state. Cells mutated are on the
`ground crash #651` and `ship crash #669` lines. A saturated consumed-joule total is marked with `+` instead of
wrapping negative.

The `voidcraft/collision` logger emits one line per episode transition at DEBUG, or at INFO with
`-Dvoidcraft.bridgeDiagnostics=true`. The Bug Recorder's authorized server trace adds episode open, commit and
final retirement events with server tick, simulation tick, ship keys and the shared episode ID. An operator who
loses permission during recording has the queued server trace discarded before it can be sent.

## Contact episodes (`collision episodes`)

| Command | What it does |
|---|---|
| `/voidcraftdev collision episodes` | Prints Issue #647's contact episode book: the boot generation, how long the last observation took, the bytes written, the count of every event kind, each open and recently ended episode (identity, pair, state, pulses, continuing witnesses, anchors, separated, the joule ledger with each release by reason) and what the boot read from `<world>/voidcraft/collision/`. |
| `/voidcraftdev collision episodes trace` | Prints the last 256 events of the book's trace, each with its tick, episode and joules: what was queued, gated, capped, refused by backpressure or a cap, reserved, committed, rolled back, deferred, separated, closed, cancelled or expired, and every duplicate fact, stale epoch and duplicate acknowledgment. |

Neither prints a cell, block or component of either hull. `-Dvoidcraft.bridgeDiagnostics=true` logs every event at
INFO on `voidcraft/collision`. See [`collisions.md`](collisions.md) ("Contact episodes and the work ledger").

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
5. **Place your `voidcraft:helm_console` on the hull first, then** run
   `/voidcraftdev fixture install here`. Order matters, and it is not fussiness: a console is a
   real block, so placing one joins it to the ship, adds its mass, and moves the centre of mass
   away from the point the rig laid its thrust arms about, and away from the mass its thrust was
   rated against. Neither is fatal any more — the same-column layout above keeps the parasitic
   torque under a millinewton-metre even when the mass drifts — but the rig will be sized for a
   hull it is no longer bolted to. If you have already installed,
   `/voidcraftdev fixture reset here` after placing the block puts both back on the real mass. Expect a one-line summary naming the reactor, storage,
   consumer, breaker, thruster, emitter, and station identities it created, the anchor it used and
   the hull mass it read, and the thrust it rated each thruster for.
6. Run `/voidcraftdev inspect component here`. Expect `live=52 shown=52 truncated=false` on the
   documented 122 500 kg plate (a live run against this exact scenario measured 52 for
   `verification/issue-26-guided-weapons-point-defense`; hull-dependent, see below — trust
   `DevFixtureRig.totalConduitCountFor` for whatever hull is in front of you, not this number),
   followed by one line per component: four trunk components (reactor, storage, consumer, breaker),
   the trunk and riser conduits the vertical and lateral banks need to reach a hub four columns out
   (hull-dependent), twelve thrusters, six emitters, and Issue #26's launcher mount, magazine, and
   point-defense mount (see below). Tractor T1 adds one tractor emitter, so that same plate now
   reads one more.
7. Wait a couple of server ticks (power topology convergence is not instantaneous — ADR-0002's
   derived-state latency table applies), then run `/voidcraftdev inspect power here`. Expect
   `networks=1` once the line has formed, and `isolated=0`.
8. Run `/voidcraftdev inspect component here` again and look at the twelve `thruster/maneuvering`
   lines. Each should now read `power=1.00`: that number is written by the authoritative P5
   allocator from the watts its network actually served, and it is the whole point of the rig's
   sizing. `power=0.00` on a thruster means the trunk is not reaching it — check `inspect power`
   for more than one network, which is what a tripped breaker looks like.
9. Run `/voidcraftdev inspect propulsion here`. Expect `feasible=12 excluded=0`. An
   `excluded=POWER_STARVED` line here is the same fault as `power=0.00` above, seen from the
   propulsion side.
10. **Fly it.** Place a `voidcraft:helm_console` on the hull, right-click it, and press Forward, then
   try Up, Down, Port, and Starboard in turn. The ship should visibly accelerate on each — Up and
   Down show as a change in altitude rather than a change in the horizontal `Velocity` heading — and
   the screen's `Velocity` line should climb off `0.0 m/s` within a second on every one of them. Keep
   the screen open while you watch — a vanilla container screen renders the world behind it, and
   closing it stands you up from the seat, which releases the control lease and stops the ship. On a
   dedicated server with no player available to sit at the console,
   `/voidcraftdev helm <ship> up` (and `down`/`port`/`starboard`/`yawleft`/`yawright`) takes the
   stick with a server-origin grant instead — the same production `FlightController`,
   `ControlAllocator`, and P10 path a console key drives, bypassing only the station lease itself; see
   the `helm` row in the command table above and `scripts/helm-flight-smoke.sh`, which asserts this
   exact chain for both Forward and Up against a real dedicated server.

   **Use short bursts.** A full-deflection stick is two gravities and there is no speed cap and no
   automatic brake anywhere in the chain, so the hull is doing 70 km/h after one second and 700
   after ten. `Stop` sends an idle stick, which stops *pushing* — the ship then coasts at whatever
   speed it had. `Emergency Stop` is the only preset that actually damps velocity, and it is what
   to reach for. A ship that outruns you takes your proximity with it: once you are no longer
   aboard, every command is refused, the lease lapses, and it coasts away.

   If it does not move, run `/voidcraftdev inspect flight here` — that one command walks the whole
   chain in order and the first line that looks wrong is the one to chase:

   | Line | What it means when it is wrong |
   |---|---|
   | `1 helm: … token=Optional.empty` | nobody holds the control lease. Right-click the console again; check `inspect station` for a live seat. |
   | `1 helm: … stick:t=(0,0,0)` with a token | the press never reached the flight surface. The server log names the refusal — see `-Dvoidcraft.bridgeDiagnostics=true` below. |
   | `1a nav: lever=0.0% …` | the Helm throttle is closed: every key is a centred stick. Press +10% on the console, or `/voidcraftdev helm <ship> throttle 100`. |
   | `1a nav: … autopilot=GOTO/NO_THRUST` or `…/TARGET_LOST` | the autopilot is engaged but cannot fly: the lever is closed, or the Helm target can no longer be navigated by and she is holding. |
   | `1a nav: … power=E2 …` | the pilot gave her engines two pips: the stick, and the autopilot's, push at half the lever. Press Balance on the Helm's FLIGHT page. |
   | `2 demand: …F=(0,0,0)` with a nonzero stick | `FlightController` produced nothing; the gains are zeroed. |
   | `3 allocation: outcome=INFEASIBLE` | every one of the six translation axes and both yaw directions has an actuator that can push it, so this is no longer a rig-geometry limitation by default. Check `feasible=` first — `0` or a low count is `POWER_STARVED`, the row below. A demand this rig should answer showing `INFEASIBLE` with `feasible=12` is the ill-conditioned case the fixture-rig section above documents: real on the specific hull whose centre of mass sits on a cell boundary, and bounded — well under a hundredth of the demanded force or torque. At full deflection every translation direction still converges exactly; yaw on that same hull does not, because a lateral thruster's own torque shares yaw's axis (see `DevFixtureRig#registerLateralMember`) and the solve can spend part of the sweep cap chasing that overlap without fully resolving it — see `DevFixtureSixAxisTest#yawOnTheBoundaryHullIsBoundedNotExact` for the measured numbers. |
   | `3 allocation: … excluded=` with `POWER_STARVED` | the trunk is not reaching the thrusters; `inspect power`. |
   | `4 achieved:F=(0,0,0)` with a nonzero demand | the allocator found nothing to command. |
   | `5 published:…F=(0,0,0)` with a nonzero achieved | P10 substituted a zero — a tick-stamp or incarnation mismatch. |
   | `6 physics consumed: … applied=false` | the mailbox was empty; the frame never crossed the bridge. `engineShip=` and `at=` on the same line name the body it went to and the point it was applied at, which should be the centre of mass the arms were taken about. |
   | `7 body: static=true` | Valkyrien Skies has the hull pinned. It discards every applied force silently, and nothing Voidcraft publishes can move it. On a scenario's USS Tempest it is her drydock clamps, which hold her until the first actuator frame with a force or torque is published (the scenario logs `let go by her drydock clamps`); on any other hull, or a Tempest that was let go, it is a fault. If it persists after a command, read the server log for Valkyrien Skies' `Too many game frames in the game frame queue`: its physics thread is behind the server and the flag lags by the length of that queue (tens of seconds seen on a shared 4-CPU machine). |
   | `7 body: … speed 0.0000 -> 0.0000) across the step that held F=(0,0,0)` | nothing was being pushed during the step that pair of readings brackets. Not a fault — read it again a second later. |
   | `7 body: … speed 0.0000 -> 0.0000) across the step that held F=(0,0,large)` | the force reached the backend and the body did not respond — collision, or a wrench too small for the hull. Note the Δv on this line belongs to the wrench named **on this line**, which lags line 6 by one physics step. |

   **If every line reads right and the hull still does not move**, the remaining suspect is the
   engine's own ground contact rather than anything in this chain — for a *horizontal* stick.
   Valkyrien Skies rates stone at 2 500 kg a block with a friction coefficient of 0.6, so a landed
   hull needs more than `0.6 × 10 = 6 m/s²` before it unsticks sideways; a full stick is 20 m/s²,
   which clears that by more than three times, and ADR-0011's "horizontal force into a landed hull
   produced no measurable Δv" was measured at 2 m/s² — below the threshold, not above it. Up has no
   equivalent static-friction shield to clear: gravity is a body force, not a contact one, and the
   rig's thrust-to-weight of 2.0 (the sizing note above) means a healthy chain should show the hull
   climbing within a second of a full-deflection Up, landed or not. A hull that reads healthy on
   every line above and still will not rise on Up, or will not slide on a horizontal stick well past
   both thresholds, is worth reporting as a real anomaly rather than an expected limitation — this
   rig no longer has an axis it cannot push.

   **A headless server cannot check any of this for you.** Measured, not assumed: a hull assembled
   in open air at y=200, with its shipyard column force-loaded, reports `static=false`,
   `sleeping=false`, an advancing physics-tick index, and a velocity of exactly `0.0000 m/s` — it
   does not respond to thrust and it does not fall under gravity either. Valkyrien Skies does not
   integrate a ship's rigid body with no player connected, which is why every run that has ever
   measured motion in this repository was run with clients attached.
   `scripts/helm-flight-smoke.sh` therefore asserts the chain up to the point the engine takes the
   wrench and stops there on purpose.

   To watch the chain go the other way, `/voidcraftdev reactor scram here
   <reactor-id>`: generation drops to zero, and one tick later every thruster reads `power=0.00`
   and `excluded=POWER_STARVED`. `reactor restart` brings it back over the restart countdown.
   (`power breaker ... false` splits the trunk — `inspect power` will show `networks=3` — but it
   does **not** starve propulsion on this rig: the reactor and the battery are on the thrusters'
   own side of the breaker. Cutting a thruster off by opening a breaker needs the generation on
   the far side of it, which is the layout `PoweredFlightIntegrationTest` builds.)
11. Run `/voidcraftdev reactor scram here <reactor-id>` (the id `fixture install` printed). Then
   `/voidcraftdev inspect reactor here` should show the reactor in `SCRAMMED` mode.
12. Run `/voidcraftdev reactor restart here <reactor-id>`, then `/voidcraftdev reactor settarget here
   <reactor-id> 64`. Re-inspect over the next few ticks to see the commanded target take effect —
   and then `inspect propulsion` to see the consequence: 64 W covers eight of the twelve thrusters
   at 8 W each and no more, so the allocator serves them in key order until the watts run out and
   sheds the rest, `feasible=8 excluded=4` with `excluded=POWER_STARVED` on the four it could not
   reach. That is priority shedding doing its job, not a fault. (The rig's reactor is sized in tens
   of watts, not thousands: a target far above its declared output is simply pinned to that output
   and changes nothing visible.)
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
- **`voidcraft-adapter-vs`** (`VsTestShipFixture`): `ship spawnfixture`'s world and engine half. It lives
  here rather than in the transport module because knowing how a Valkyrien Skies ship comes into
  existence is Valkyrien Skies knowledge, and AGENTS.md keeps that behind the adapter boundary even
  when — as here — it is expressed entirely in Minecraft types.
- **`voidcraft-domain`** (`dev.voidcraft.domain.vessel`: `ShipPlatePlan`, `ShipPlateSpawn`,
  `ShipPlateException`): what is asked for and what comes back, as pure values any engine can use.
  `ShipPlatePlan` is the placement arithmetic, so the part most likely to contain a coordinate mistake
  is unit tested in a plain JVM (`ShipPlatePlanTest`) rather than only inside a running game. The
  composition root reaches the fixture through its own `ShipPlates` interface, and this suite through
  `DevShipSpawner`, a one-method interface whose only reason to exist is that the live implementation
  needs a running server and the rest of this package is tested without one.
