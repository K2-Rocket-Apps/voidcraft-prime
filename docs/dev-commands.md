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

It does **not** add gameplay. There is no supported Valkyrien Skies API to create, assemble, or
delete a ship (ADR-0002), so this suite cannot spawn a test ship — it operates on a hull a player
has already assembled in the normal way. It does not wire the Issue #23 damage pipeline into the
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
./gradlew runServer -Dvoidcraft.devCommands=true      # development client target, if invoked this way
# or, for a packaged server jar:
java -Dvoidcraft.devCommands=true -jar voidcraft-prime-server.jar nogui
```

## Command reference

Every `<ship>` argument accepts either the literal `here` (the ship managing the chunk under the
invoking player) or a decimal ship id (as printed by `ship list` or any inspect/mutation reply).
Component and reactor/actuator ids are the decimal values `inspect component <ship>` prints next to
each `component#N`.

| Command | What it does |
|---|---|
| `/voidcraftdev ship list` | Lists every currently active ship id. |
| `/voidcraftdev ship here` | Reports the ship under the invoking player, or refuses if not standing on one. |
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
| `/voidcraftdev propulsion setpowerfraction <ship> <actuator> <fraction 0-1>` | Overrides committed actuator power availability — documented as "the server-side override a test or admin uses to starve or restore an actuator". |
| `/voidcraftdev smoke run <ship>` | Installs a fixture if one is not already present, then runs ~9 checks across every subsystem and reports `[PASS]`/`[FAIL]` per check plus a summary. |

### The fixture rig

`fixture install` registers, at fixed ship-local cells so the layout is reproducible:

- one `power/generator` (the "reactor", 5000 W), one `power/storage` (2000 watt-ticks), one
  `power/consumer` (500 W), and one `power/breaker`, placed in an adjacent line so
  `PowerNetworkSystem`'s adjacency-based topology forms one real network;
- two `thruster/maneuvering` actuators, opposing thrust vectors;
- six `shield/emitter` components, one associated with each of the six `ShieldRegion`s;
- a shield field box refitted to the ship's real block extent (through `ShieldCommands.setGeometry`
  with `SERVER` origin, plus a 1.5 m standoff), because the default
  `ShieldFieldGeometry.standard()` box sits about model coordinate `(0, 0, 0)` and Valkyrien Skies
  places shipyard coordinates far from that origin — without the refit, hits classify against a box
  the hull is nowhere near;
- one `engineering` and one `helm` station, bound via `StationRegistry.bind`.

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
3. In-game, place a small block platform and assemble it into a Valkyrien Skies ship using VS's
   normal assembly mechanic (this suite cannot do this step for you — see "What it does and does
   not do" above).
4. Stand on the assembled ship and run `/voidcraftdev ship here`. It should report the ship's id
   (for example `you are on ship#1@epoch 3`).
5. Run `/voidcraftdev fixture install here`. Expect a one-line summary naming the reactor, storage,
   consumer, breaker, thruster, emitter, and station identities it created.
6. Run `/voidcraftdev inspect component here`. Expect 12 lines: `live=12 shown=12 truncated=false`
   followed by one line per component.
7. Wait a couple of server ticks (power topology convergence is not instantaneous — ADR-0002's
   derived-state latency table applies), then run `/voidcraftdev inspect power here`. Expect
   `networks=1` once the line has formed.
8. Run `/voidcraftdev reactor scram here <reactor-id>` (the id `fixture install` printed). Then
   `/voidcraftdev inspect reactor here` should show the reactor in `SCRAMMED` mode.
9. Run `/voidcraftdev reactor restart here <reactor-id>`, then `/voidcraftdev reactor settarget here
   <reactor-id> 3000`. Re-inspect to see the commanded target take effect over the next few ticks.
10. Run `/voidcraftdev shield hit here <x> <y> <z>`, using coordinates on or just outside the hull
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
11. Run `/voidcraftdev smoke run here`. Expect 9 `[PASS]` lines and a `9/9 passed` summary once
    topology has had a moment to converge; a run immediately after `fixture install` in the very
    same tick may show the power-topology check as `[FAIL]` honestly (topology takes at least one
    further tick to publish — this is a real system property, not a bug in the check).
12. Run `/voidcraftdev fixture remove here`, then `/voidcraftdev inspect component here` again.
    Expect `live=0`.
13. As a non-op player (or after removing permission level 4), attempt `/voidcraftdev ship list`.
    Expect the command to be unavailable (does not tab-complete, refused if typed directly).
14. Restart the server **without** `-Dvoidcraft.devCommands=true` and confirm `/voidcraftdev` does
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
