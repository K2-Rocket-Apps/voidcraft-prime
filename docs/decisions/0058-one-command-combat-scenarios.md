# ADR-0058: One-command combat scenarios — a scripted-crew framework on the production path

- **Status:** **Accepted** — `/voidcraftdev scenario dogfight|ambush|damage-control` stage, crew and
  fight a whole engagement from one typed command on a real dedicated server, and in-process on
  every `./gradlew build`.
- **Decision date:** 2026-09-26; **Amendment 1:** 2026-12-29 (the ambush in space, its turn under fire, and the
  observer carried there); **Amendment 2:** 2026-12-31 (the ambush's live and in-process fights made the same, and
  ALL STOP holding the Warden)
- **Builds on:** [Issue #171](https://github.com/CrazyMan28/voidcraft-prime/issues/171) and
  [ADR-0057](0057-first-playable-combat-scenario-and-its-live-rig.md), whose engagement this makes
  repeatable without pasted `/setblock` lines, external scripts or a claim file edited by hand.
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0003](0003-scale-tiers-budgets-fixtures-replication-profiling.md),
  [ADR-0018](0018-station-sessions-leases-and-the-shared-command-surface.md),
  [ADR-0055](0055-live-fire-server-seats-and-the-cascade-rig.md)
- **Player guide:** [`docs/quick-combat-scenarios.md`](../quick-combat-scenarios.md)
- **Verification record:** [`verification/combat-scenarios/`](../../verification/combat-scenarios/README.md)
- **Verification harness:** `ScenarioFrameworkTest`, `ScenarioCrewRosterTest`,
  `ScopedDamageClaimsTest`, and `DogfightScenarioIntegrationTest`,
  `AmbushScenarioIntegrationTest`, `DamageControlScenarioIntegrationTest` (in-process, full
  production composition over the fake adapter, every build); `scripts/combat-scenarios-live.sh`
  (live: one dedicated server, one development client under Xvfb, one typed command).

## Context

Issue #171 proved that two crewed ships can fight on the production systems, but reproducing it
live took fifteen minutes of pasted layout lines, a hand-edited `damage-claims.txt`, developer
fire commands for the enemy, and a harness copied into the client. A developer who wants to watch
ships fight, or check that a change did not break the chain, needs one command that does all of it
safely in whatever world they are standing in, can be stopped at any time, and can be started again
without a restart.

The risk in building that is obvious: a "scenario" is the easiest place in the codebase to grow a
fake combat simulator — subtract shield charge directly, teleport a round onto the target, declare a
ship dead after N hits. Everything below is shaped to prevent that.

## Decision D1 — The scenario decides *when*; production decides *what*

A scenario is a list of steps. Each step either presses something through a production entry
point or waits for committed state to reach a condition. There is no step that writes a shield
charge, a block, a component's health, a throttle, a lock state, a projectile or a power figure.
The presses are exactly those a person at a console makes:

| Role | How it acts | What decides the outcome |
|---|---|---|
| Helm | `HelmManeuvers.forButton` envelopes through `StationGateway` | `HelmCommands`, `FlightController`, `ControlAllocator`, P10 thrust on the Valkyrien Skies body |
| Tactical | Next Target (`BridgeStatusSource.nextDesignationToken`), Fire and Launch via `TacticalFirePresets` | sensor sweep and knowledge ledger, lock registry, `WeaponFireHandler`/`LauncherFireHandler`, projectiles, shields, damage |
| Engineering | `reactor.set_target` / `reactor.restart` envelopes | the reactor thermal model |
| Damage Control | `RepairSystem.start` on the server's own work orders | `RepairSystem`'s validation, hazard gate, duration and revision-fenced commit; discovery re-authors |

Outcomes are read back from the same registries the inspect commands read. `Raider DISABLED`
requires all of: its launcher and array served 0 W with no generation on the launcher's network,
read from an allocation that exists (a ship deleted from under the scenario is not "dark"); its
spinal mount unable to fire — destroyed, or unpowered with whatever charge its capacitor held spent
by its own gunner's Fire press and a last press rejected `INSUFFICIENT_RESOURCE`; its contact on
the enemy aged out; and its gunner's Launch press refused at the console with `NO_DESIGNATION`.
"No power" alone is not enough: an unpowered tube still launches (#239), and a capacitor keeps its
charge — the in-process dogfight shows the raider firing that last charge after its plant is gone.
A subsystem consequence means a thruster the allocator can no longer feed; a recovery means those
same thrusters take throttle again on a Forward press that was actually drained. The ambush's
two-attacker claim is checked, not narrated: each raider's hits are attributed through the damage
pipeline's own cause references (`weapon:<mount>`, `projectile:<round>`), recorded as the gunner's
press produces them.

## Decision D2 — Crew are server-origin station seats; the roster waives only what needs a body

A scripted crew member is a `StationGateway` session opened with `StationAccessMode.SERVER`, the
mode ADR-0055 introduced for server-run automation, which waives only the proximity check. It takes
the console's real control lease (Helm and Tactical are exclusive), renews it every tick, and is
refused exactly as a player would be when a lease, token, sequence, rate or permission check fails.
Session keys come from a reserved range near `Long.MAX_VALUE`, with the run number as incarnation,
and actors from a reserved range, so they never collide with players.

Repair has no server-seat equivalent: `FabricRepairAccess` requires a live `ServerPlayer` holding
the tool within reach. `RepairAccessPort` documents itself as serving "players, automation, NPC
crew, and future repair drones", so `ScenarioCrewRoster` is composed in front of the player ports,
always, and is empty unless a scenario enlists someone. An enlisted crew member is admitted without
holding the recipe's tool (of any kind), a reach check and a player's permission level, **only for
the ship they crew**, and their material is escrowed, consumed or refunded from a locker exactly
once. The script restocks that locker before each order, so material is not a constraint for scenario
crew as it is for a player. Every other check is `RepairSystem`'s own. Every other actor goes to the player ports unchanged
(`ScenarioCrewRosterTest`).

These are scripted demonstrations, not NPC crew and not enemy AI (#46, #47): no crew member
perceives or decides anything. A future NPC or enemy controller should reuse the same seats and
presses, which is exactly why the crew here have no private shortcut.

## Decision D3 — Scenario ships are claimed in memory, scoped to the run

A damage hit needs a claim. Issue #171's live run wrote `damage-claims.txt`; a one-command scenario
must not rewrite the operator's file in a world a player owns. `ScopedDamageClaims`
(application layer) holds claims granted by trusted server state for ships it created, keyed by a
scope (`scenario-<run>-<id>`), and `DamageProtectionPolicies.configured(claims, scoped)` consults
it only for a ship the file does not claim. A grant for a ship the file claims is refused, a scope
cannot take another scope's ship, grants are bounded (64), and `revokeScope` removes a run's claims
at once (`ScopedDamageClaimsTest`). Nothing here widens who may hit an operator's ship; with no
file and no scope, a hit still fails closed as `PROTECTION_UNCONFIGURED`.

This is the one change outside the developer-only composition, and it is inert unless a scenario
grants something.

## Decision D4 — A tick-driven state machine with a watchdog on every wait

`ScenarioManager` is composed only behind `-Dvoidcraft.devCommands=true` and ticked once per server
tick in P3, after the station drain, so a script reads last tick's committed state and its presses
drain next tick as a console's do. A run moves `SETUP → READY → RUNNING → COMPLETED | FAILED |
CANCELLED`, then `CLEANUP → CLEANED` when stopped. At most 16 steps finish per tick; nothing sleeps,
blocks, spawns a thread or a process. An exception outside a step fails the run, never the server
tick. An ended run keeps its crews seated (and so its locks and sensor observers) until it is
stopped; a run that fails before any ship exists cleans itself up and frees the slot at once. Every waiting step has a timeout (at most 6000 ticks) and a
diagnosis, so a stall ends the run with a line such as "timed out after 1200 ticks waiting for
Raider's lock on Resolute to settle and hold; lock ACQUIRING (cause ...)". A failed or completed run
leaves its battlefield standing for inspection. One run at a time.

Everything a run takes — force-loaded chunks, pads, ships, the observer's position and game mode,
seats, damage watches, claims — is recorded at the moment it is taken in `ScenarioResources` and
released newest first on `stop` (and on server shutdown), continuing past a failing release and
reporting it — including a ship the engine still has after `vs delete`, and an observer who is
offline. An observer who disconnects is put back before the server saves them; one who was offline
at stop is put back when they rejoin. `DogfightScenarioIntegrationTest` stops a completed dogfight, asserts no force-load,
pad, ship, claim, roster entry, damage watch, open seat or projectile is left, and starts it again.

## Decision D5 — Staging uses the same substitutions ADR-0055 and ADR-0057 did, and says so

- **Ship creation and deletion.** Valkyrien Skies 2.4.11 publishes no create or delete API, so a
  plate is assembled with the assembler item (`VsTestShipFixture`, as `ship spawnfixture` does),
  the ship is named with `ServerShip.setSlug` (`voidcraft-<scope>-<ship>`, so an operator can find
  it), and it is deleted with `vs delete @v[id=<engine id>]` — by id, which is unique, from the
  plate's ticket, so a stop before discovery still deletes exactly that ship. Ships are placed once,
  when created; nothing moves them afterwards.
- **Hull blocks** are committed with `ShipBlockPort.commit`, the path `fixture cascade` uses; every
  component is then authored by discovery from those blocks.
- **Reactor caps.** A placed warp core declares 1024 W and sheds heat for about 538 W (#241), so
  each ship's engineer caps its cores at 450 W through its Engineering station before combat.
- **The arena.** The survey tries in front of, left of, right of and behind the player. Each
  candidate is force-loaded and judged only once all of its chunks are loaded, because a heightmap
  of a chunk that is not loaded reads as the build floor. A candidate is refused when it touches
  shipyard space, would reach the build limit, has no ground, or has an entity or any ship in it
  (Valkyrien Skies' `getIntersecting`), each with the reason; a roofed dimension is refused. Pads
  are laid on top of the highest surface in the footprint, so they never replace a block, and
  removed on stop only where the pad block still stands.
- **Packed ice.** Pads are packed ice, as in ADR-0057 D3: on ordinary ground a hull this tall tips
  when its engines fire. This is the terrain, not a physics change.
- **Geometry.** The raider stands 190 m off, beyond the torpedo's ~153 m arming run and inside the
  spinal mount's 256-cell range (not a beam turret's 128, #240). Its spinal mount is laid on the
  line to the warship's Deck 6 aim cell, measured through both frames when it is built. It stands
  on four corner legs as well as the 7 × 7 assembler plate: on the plate alone its centre of mass
  is behind its support, and a lean of a fraction of a degree walks a fixed mount's line metres off
  at 190 m. Live, without the legs, its return beam touched nothing; with them it hit. A full-width
  skid was tried first and was worse: its weight at the bottom pulled the centre of mass — which a
  guided round steers at — below the plant, so later torpedoes tunnelled through without reaching
  it and the second of two live runs failed. Every shot that touches nothing is announced with how
  far each ship has turned and moved since it was fitted, which is how both were diagnosed.
- **The observer** is switched to spectator and moved; every camera position keeps every ship within
  120 m, inside Valkyrien Skies' default 128 m client load distance, because a beam is drawn from
  its mount on a ship the client must have loaded.

## Decision D6 — The framework is small and the three scenarios share one set of combat steps

The framework is the manager, the run, the step record, resources, the context and the crew. The
combat vocabulary (`CombatSteps`: board, cap reactors, helm burn, await contact, designate, await
lock, fire, launch, await consequence, repair, proven thrust, camera cut, narrator, await disabled)
is written once and used by all three scenarios, so a fourth scenario is a list of those steps, not
a copy of #171.

## Independent review

Four reviewers in separate agent contexts (same model family; cross-model review was not asked for)
read the change. Three had different briefs: production architecture and correctness, scenario
honesty and the live harness, and a player's world and the UX. Their findings, all fixed and re-run:

- the live ambush could not start: `Raider A` became a slug with a space, which the fixture
  rejects; the fake stage never checked, so the in-process test passed (the fake now enforces the
  same rule);
- `DISABLED` ignored a charged capacitor, accepted any local refusal, and counted a vanished ship
  as dark; `RECOVERED` could pass with nothing starved; a Helm burn could pass without moving (the
  in-process harness now integrates published thrust, with damping standing in for pad friction);
  the ambush's multi-attacker claim was narrated, not checked;
- cleanup said "complete" when a ship survived `vs delete` or the observer was offline, and a stop
  before discovery leaked the engine ship;
- the survey read unloaded chunks as the build floor, could not see a player's parked ship, and a
  "no safe arena" failure blocked the next attempt;
- seats lapsed once a run ended, a drain record filled and stopped answering, a torpedo launch was
  matched to an older round, reactor-cap presses were never retried, each side's gunners could hit
  their own side, and the narrator scanned every component every tick (now only after a commit);
- the live script could kill an unrelated dev server, did not restore `server.properties`, and did
  not assert what a stop left behind.

A fourth reviewer then checked the fixes against the list, confirmed all of them, and found what the
fixes themselves got wrong, also fixed and re-run live: auto-cleanup announced "nothing left" even
when a plate had survived `vs delete`; a Fire refused for any reason counted as an empty capacitor;
a thruster already starved before the fight could count as a consequence; the rejoin restore ran
inside Fabric's JOIN, before the player is added to their level; and the script counted each stop's
cleanup line twice.

## Consequences

- One command replaces ADR-0057's manual walkthrough for watching a fight. ADR-0057's rig stays:
  it drives a *player's* client through the consoles, which this does not.
- The damage protection policy has a second, in-memory claim source (D3).
- `RepairSystem` is always composed with the roster in front of the player ports (D2).
- The in-process integration tests run the full production composition for three engagements on
  every build, about 12 s together on the development host.

## Findings

- **#225 does not reproduce on the shipped damage paths.** `WeaponSystem` and `ProjectileSystem`
  both use `DamageState.mintRequestSequence`, so a second attacker's hit is never refused by the
  first attacker's watermark; the ambush commits both raiders' hits against one hull.
- **A camera cannot be closer than ~70 m to either ship** in a 190 m engagement while keeping both
  loaded at the default 128 m load distance; the cuts sit at that limit.
- **A spinal mount tunnels.** After its first hit, a fixed mount's later shots go down the channel
  the first one cut and touch nothing; each such shot is announced with how far both hulls have
  turned and moved since they were fitted, which is how the two live geometry defects below were
  found. The torpedoes do the finishing work.
- **Two live-only geometry defects**, both invisible in-process: the raider stood on the 7 × 7
  assembler plate with its centre of mass behind it, so a sub-degree lean sent its return beam past
  the Resolute (fixed with corner legs); and its plant sat a block above and behind the centre of
  mass its guided rounds' craters lead to, so on two of four live runs the rounds tunnelled past it
  and the dogfight failed after seven volleys (fixed by laying the plant on the measured centre of
  mass, x −4.25, y 9.5, z launcherZ + 5.0).

## What was not verified

- No person other than the author has run the scenarios.
- The live runs are on one host with software rendering; the client frame times recorded are that
  host's, not a target.
- A world with obstacles in every candidate direction was exercised in-process only.

## Amendment 1 (2026-12-29) — The ambush in space: a turn under fire, and the observer carried there

The owner's 28 December `scenario ambush` ended "Raider B still has power after 6 salvos" while the in-process test
passed. Two causes were proved, and a review of the first fix found more. This amendment records what the ambush
does now.

- **The harness models ADR-0108.** `ScenarioHarness` gives `ProjectileSystem` the shield bank's field lookup, as
  `VoidcraftBootstrap` does, so an in-process round meets a charged face at its bubble and detonates there. Before,
  every in-process round flew through every bubble to the hull. `AmbushScenarioIntegrationTest` asserts a line that
  only such a round can print (`<ship> <REGION> shield struck by projectile`). With the lookup taken out again, that
  assertion fails ("no round met a charged face").
- **D5, where the ambush is fought.** The ambush is fought in `voidcraft:space` at the x, y and z it was asked for,
  as the Fleet Battle is. On a pad under gravity the pad holds the Warden, and her thrusters cannot turn her. In
  space the survey runs as anywhere else. Its pads are laid and removed as before, and carry no weight there. A
  roofed dimension is still refused.
- **D5, the observer.** The text above describes the first version: an observer switched to spectator and moved.
  Every scenario now makes the asking player a Creative observer where they stand. The ambush and the warp scenarios
  then carry that player to space with `ScenarioStage.boardPlayerAcross`, and `stop` puts them back. A carried
  observer who logs out is saved in their own game mode, so nobody is left in Survival in vacuum. If the run still
  stands when they come back, they are its Creative observer again where they are; if it has ended, they are put
  back where they stood. `CarriedObservers` (application) keeps that record and `FabricScenarioStage` acts on it;
  the fake stage mirrors it.
- **D6, `CombatSteps.bearOn`.** A step that turns a ship's fixed mount onto a target with the Helm's own Yaw Left,
  Yaw Right and All Stop keys, through the station pipeline, until the mount bears and her turn has settled.
  - It flies her on the engine's own angular velocity about the world's up. Her frames' change over five ticks is
    used only when the engine cannot be asked, because that average reads late. On a hull that gains a degree a
    second each tick a thruster burns, the lag kept her hunting about the line.
  - Each time she reverses on the line, the pilot halves the throttle, which scales the rotation stick. The least
    is 12 %. The pilot puts the throttle back to full off the line and before the step ends, because full is where
    every scenario flies.
  - A turn that cannot be made says why, in words:
    - the mount is destroyed;
    - a press was refused (naming the press and the code);
    - the target is more than 30 degrees out of the plane her yaw turns in, refused at once;
    - she came no nearer the line by half a degree for 10 s, whatever keys were pressed, so switching keys is not
      progress;
    - the target is past the mount's own reach once she bears;
    - the step's limit ran out.
  - Each says how far off she is, how many main engines and manoeuvring thrusters she has left, how many are starved
    and how fast she drifts. Her drift and the range are reported, never taken off: she has no reason to stop, and
    the reach check names the range if it ever matters.
  - `BearOnIntegrationTest` and `BearingTest` cover each case.
- **D6, `CombatSteps.damageControl`.** Damage control that works while another step is the one waited on. It takes
  the same orders `repair` would, in the same order, through the same pipeline. During the ambush's turn it mends
  conduits and components. It does not rebuild a lost thruster: `RepairSystem` rebuilds a block from its type alone
  (`BlockMutation.SetBlock` without a facing), so a rebuilt nozzle would come back unoriented. That gap predates this
  amendment and is not fixed here.
- **The raiders fire while she turns.** The first fix meant them to and they never did. Its "never pressed" value was
  `Long.MIN_VALUE`, so `now - pressedAt` overflowed negative and no press was ever due. With them firing, their
  torpedoes come through her starboard face during the turn. The rounds steer at her centre of mass, which her main
  engines are level with. With the engine's own masses (the `ENGINE_MASSES` variation) they took all four main
  engines inside the first turn, and she could not stop it.
- **The patrol fit.** The fight was tuned in its fittings, never by quieting the raiders. The Warden is
  `ScenarioHulls.patrolWarship()`: the Issue #31 warship plus two manoeuvring thrusters that push her astern, one on
  each trunk of Deck 2, plus two more layers of armour outboard of her starboard skin, from her keel to Deck 6, along
  her engine room. Every nozzle the warship has pushes her forward. So she yawed only by pushing one side forward,
  and once her starboard engines were gone nothing stopped a turn to starboard. The belt keeps the raiders' rounds
  from reaching her engines within a turn. With these changes she disables Raider B in every in-process variation,
  in three or four salvos, with both raiders launching during every turn (`roundsLaunchedWhileSheTurned > 0` is
  asserted).
- **Why a yaw is 500 kN forward.** A pure yaw demand on the warship is answered with about 500 kN of forward thrust.
  Every warship nozzle faces north and pushes her bow-ward, so the allocator can yaw her only by pushing one side.
  The 1,932,160 N m yaw torque over 500 kN is a 3.86 m arm. Under a saturated demand,
  `ControlAllocator.allocateAttitudeFirst` falls back to its plain trade when an attitude-holding force would be under
  a quarter, which is that case. The allocator was not changed; the patrol fit's astern pair gives her a couple both
  ways.
- **Timescale.** At 0.5 the ambush takes a different number of salvos than at 1.0. ADR-0059 slows Voidcraft's
  simulation and not the hull's motion, and the turn under fire mixes the two. `TimescaleScenarioIntegrationTest`
  therefore holds the ambush to the same steps up to its first turn and to the same verdict, and damage control to
  the same steps throughout.

What was not verified:

- The Fabric rejoin wiring has not run in a real game. The live run starts the ambush from the server console, so
  nobody is carried.
- Warp's rejoin shares the code path, but no warp test logs a player out and in.
- `bearOn` turns about the world's up only. The pitch and roll she picks up while turning are not flown out.
- That every part of the patrol fit and the pilot is needed on its own was not measured part by part. Before the
  belt, `ENGINE_MASSES` failed (all four main engines lost in the first turn). Before the belt, `THREE_PHYSICS_STEPS`
  also failed without the throttle easing, hunting 0.9 degrees off the line, and passed with it. With the belt, the
  last run eased the throttle only in `FACING_NORTH`.

## Amendment 2 (2026-12-31) — The same fight live and in-process, and ALL STOP holding the Warden

After Amendment 1 the live ambush won on its last salvo (salvo 6 of 6, both runs), while in-process the Warden won in
three or four. A fight one shallow hit from failing was not finished. The weapons and the damage were the same in both:
each torpedo arrived with 2,000 and removed 26 to 30 blocks. What differed was where they landed and how the harness
moved the hulls.

- **Diagnostics.** With `-Dvoidcraft.bridgeDiagnostics=true`, `ScenarioDamageLedger` (now also a
  `DamageSubmitObserver`) logs on `voidcraft/scenario-damage` a `hit` line for every hit on a watched ship, in her own
  cells and with her centre of mass and pose, and a `plan` line for what it cut. `AmbushScenario` logs an
  `aim salvo N at B` line before each salvo is assessed: the lock solution's believed point against Raider B's true
  centre of mass, the range, sigma and quality. Without the flag they are `DEBUG`. The harness wires them as
  `VoidcraftBootstrap` does, so the same salvo can be compared number by number.
- **The harness weighs hulls as the engine does.** A guided round steers at its target's centre of mass. Under the
  harness's uniform 500 kg a block, Raider B's sat 0.04, 1.88 and 1.00 m from her first reactor core; live it sat 0.75,
  0.51 and 1.03 m. So every in-process torpedo landed elsewhere: the first struck a shield emitter and three conduits
  and the third took both generators, where live nothing was struck until the fourth. `ScenarioHarness.VS_MASSES`
  reads every `vs_mass` file on the classpath (`VsMassTable`), and every ambush variation uses it.
  `raiderBIsWeighedWhereTheEngineWeighedHer` was red under the old masses.
- **The harness assembles a plate in the dimension asked for.** `FakeScenarioStage` built every plate in the
  overworld, so a hull built in `voidcraft:space` was flown by a Helm that carried her weight: the Warden was asked for
  29.5 MN of lift in-process and none live. Its shipyard claim is now in her own dimension too.
- **The harness ticks projectiles in every dimension a ship is in**, and the overworld, as `VoidcraftBootstrap` ticks
  every loaded level. With plates in space and projectiles ticked only in the overworld, no round landed.
- **The ambush is flown at the live physics rate.** The fake integrates 1/60 s a physics step, and the harness's
  default is one step a server tick, so a hull moves at a third of its live speed while the raiders fire at their live
  rate. Under the engine's own block inertia at one step her yaw rate read 2.8 degrees a second while her pose turned
  0.93, her 24.7 degree turn took 47 s, and return torpedoes struck her sixteen times in it. Every ambush variation now
  flies three steps a tick, Valkyrien Skies' 60 Hz, but `ONE_PHYSICS_STEP`, which keeps the old default.
- **Why the live fight needed six salvos: ALL STOP could not hold her.** Live (`inspect flight` every 3 s), she came
  out of her turn drifting (+0.096, +0.023, +0.045) m/s and rolling at 0.0012 rad/s. ALL STOP asked for 206 kN against
  the drift and a growing roll torque, and the allocator answered INFEASIBLE with nothing delivered for 30 s: every
  nozzle she had pushed along her own z. Her spinal mount looks along her own -x, so the drift opened the range, 198.64
  to 201.20 m over six salvos. A guided round steers at the lock's belief, which `SensorSweep.estimateOf` snaps to a
  world grid of about 1.92 m at 200 m, and the believed point jumped a whole cell between salvos 2 and 3 and again
  between 4 and 5: each jump began a new hole. In-process, where the fake gave her no drift, the error stayed
  (-0.17, -0.78, 0.31) and every torpedo dug the same hole.
- **The Helm is not wrong.** The same live sample on two hulls with thrusters on every axis (`scenario` not involved:
  an Endeavour and a Strake spawned in space, pushed to port and rolled with the Helm's keys, let go on ALL STOP)
  brought each to rest and level within 8 and 6 s, with what was delivered equal to what was asked. A hull that keeps
  drifting or turning after ALL STOP is one whose thrusters cannot do it; `inspect flight` lines 2 to 4 say so.
- **The fix is her fit.** `ScenarioHulls.PATROL_STATION_THRUSTERS`: six manoeuvring thrusters on her port trunk,
  each beside one of its conduits. One pair pushes along her x below her centre of mass and one above, giving her pure
  x force or a couple about her z; a third pushes up and down. Nothing about the raiders, the weapons, the damage or
  `MAX_SALVOS_AT_B` was changed. `DRIFTING_AS_LIVE` gives her the live drift and roll once as she comes out of her
  turn, and `allStopHoldsHerAfterHerTurn` requires her under 0.01 m/s and her pitch and roll rate under 0.0002 rad/s
  200 ticks later (her yaw is her pilot's, who trims it before each salvo). With the old fit it was red at 0.0987 m/s
  and 0.00121 rad/s (and `BLOCK_INERTIA` alone drifted 0.104 m/s, as the live hull did); with the new one it is
  0.00003 m/s and 0.00015 rad/s.
- **Two salvos to spare.** `assertDisabled` now requires at most `MAX_SALVOS_AT_B - 2` salvos. In-process every
  variation wins in three or four. Live (`snapshots/smoke-ambush.sh`, twice) she won on salvo 4 both times, in 75.7 and
  75.8 s against 88.3 s before; the range stayed 198.85 to 199.09 m, the aim error stayed (-0.78, -0.61, 0.79) on one
  cell, and she was at rest within 6 s of her turn.

What was not verified:

- The fit was not measured part by part: whether the up and down pair is needed on its own was not tried.
- The live runs fight in `voidcraft:space` from the server console; nobody watched them in a client.
- `bearOn` still turns about the world's up only. She pitched about 2 degrees in her turn live and up to 5 under the
  engine's block inertia in-process; ALL STOP levels her afterwards.
