# ADR-0059: Developer simulation timescale — gating the whole Voidcraft tick, not the server

- **Status:** **Accepted** — `/voidcraftdev timescale [<scale>|reset]` slows Voidcraft's
  simulation between 0.1× and 1.0× on a live server, behind the existing developer-command gate.
- **Decision date:** 2026-09-26
- **Owning request:** the repository owner's direct request for developer slow motion of the
  one-command scenarios; there is no separate GitHub issue.
- **Amends:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md) Decision D2 ("every phase
  runs once per Minecraft server tick"), for developer tooling only; see D1 below.
- **Builds on:** [ADR-0058](0058-one-command-combat-scenarios.md), whose scenarios are the consumer.
- **Developer guide:** [`docs/dev-commands.md`](../dev-commands.md), "Slow motion (`timescale`)".
- **Verification harness:** `SimulationClockTest` (accumulator, parsing, runtime changes);
  `DevTimescaleTest` (replies and validation); `DevCommandsTimescaleTest` (the Brigadier tree and
  the permission gate);
  `BridgeStationBridgeClockTest` (console stamps); `ProjectileClientStateTimescaleTest` (the client
  projectile clock and the packet); `TimescaleScenarioIntegrationTest` (all three scenarios
  in-process under the clock, every build);
  `COMBAT_SCENARIOS_TIMESCALE=0.25 scripts/combat-scenarios-live.sh dogfight --stop-restart` (live).

## Context

A developer watching a scenario wants the fight slowed down while they fly around it. Minecraft
1.20.1 has no `/tick rate`, and slowing the server (sleeping its thread) would slow the developer's
own movement, chat and chunk loading with it. What needs slowing is Voidcraft's simulation, and it
must slow as one thing: a weapon that recharges at full speed while the narrator runs at a quarter
would be a different fight, not a slow one.

Every Voidcraft duration — cooldowns, capacitor charge, shield recharge, projectile flight, repair
work, lease timeouts, scenario watchdogs — is counted in ticks of the one `TickStamp` the pipeline
stamps in P0 (`VsShipAdapter.beginTick`). That makes the stamp, not any one system, the right
thing to slow.

## Decision D1 — Gate the whole P0–P10 pipeline on an integer accumulator

`SimulationClock` (`voidcraft-application`, pure) is advanced once per server tick in
`START_SERVER_TICK`. It adds the scale's thousandths to a carried integer and admits a step, and
pays back a thousand, whenever the sum reaches a thousand. On an admitted tick both halves of the
pipeline run exactly as before; on any other tick neither runs. There is no per-system "sometimes
tick this" and no floating point: after `n` server ticks at one scale the steps taken are exactly
`floor((carried + n × thousandths) / 1000)`, so 0.25 is every fourth tick and 0.1 every tenth
forever. A scale change applies from the next server tick and keeps the carried fraction, so no
step is lost or duplicated by changing it mid-run.

This amends ADR-0002 D2 only in *which* server ticks the phases run on. Within a step the phases
still run once, in order, on the server thread, and at the default 1.0 every server tick is a step.

## Decision D2 — The Voidcraft tick is the server tick minus the ticks skipped

The stamp becomes `serverTick − skipped`. At 1.0 from start-up that is the identity, so an
un-slowed server stamps what it always stamped. Below 1.0 it advances by one per step and not at
all on a skipped tick. It never decreases, and returning to 1.0 does not jump it forward, so no
lease or cooldown expires because the scale changed.

Stamps taken outside the pipeline must agree with it, or a console's lease would sit in the
gateway's future. `BridgeStationBridge.simulationTick` is the one translation for the adapter:
`BridgeStationBlockEntity` (binding, seat holds, key presses, unbind) and the disconnect handler use
it. `BridgeStationDiagnostics`' log rate limiting and the scenario's server-tick cost sample stay
on the server clock, because they measure the server, not the simulation.

## Decision D3 — Valkyrien Skies hull motion is not slowed, and forces are not rescaled

The physics bridge contract already tolerates a step that publishes less often than the server
ticks: the actuator mailbox is a non-consuming slot the physics thread re-applies until replaced
(ADR-0002 D3), the result ring drops oldest so P1 always reads the newest kinematics, and ingest
rules are physics-tick-index based with a jump bound of 4096 — far above the ~30 physics steps
between two 0.1× steps. So skipping P1 and P10 on a skipped tick breaks no contract.

What it cannot do is slow the rigid body. Valkyrien Skies 2.4.11 integrates on its own thread in
real time and exposes no speed setting. Rescaling the published wrench was considered and rejected:
scaling force by the timescale keeps velocity change per step but not distance, scaling by its
square is exact only from rest, and either one breaks a hover, because gravity and ground contact
are applied at full strength while thrust would not be. So the frame is held, a burn lasts N / scale
server ticks, and a hull moves at its real speed. The helm assists stay stable down to 0.1: held
for a 0.5 s sample period, combined damping of at most 1.3 s⁻¹ linear and 1.8 s⁻¹ angular gives
kT ≤ 0.9, and heading hold alone (1.5 s⁻², 0.6 s⁻¹) has discrete eigenvalues of modulus ≈ 0.94 —
stable, lightly damped. The consequence is stated wherever the command is documented, and measured
below rather than hidden.

## Decision D4 — Developer tooling, not gameplay

The command sits in `/voidcraftdev`, so it inherits `-Dvoidcraft.devCommands=true` and permission
level 4. The clock is created per server start and not persisted, installed with the other bridges
and cleared with them on stop, so an integrated client's second world starts at 1.0. Values above
1.0 are refused: running the pipeline twice in one server tick would ingest the same physics
results twice and publish a frame nothing had consumed, which is not a faster simulation.

## Decision D5 — The client's projectile clock follows the scale

A guided round is drawn from snapshots the server sends every four Voidcraft ticks, and
`ProjectileTracks` interpolates, extrapolates (at most eight ticks) and drops a silent round (after
32) in ticks of the client's own projectile clock, with a velocity in metres per tick. Slowed, the
snapshots arrive 4 / scale client ticks apart, so on an unscaled clock a round raced up to eight
ticks ahead of its samples and snapped back — and at 0.125 or below was dropped as stale between
two of them. Review found this; `ProjectileClientStateTimescaleTest` reproduces it (a round drawn
moving backwards at 0.5) when the fix is removed.

So the scale is replicated: `SimulationTimescalePacket` (`voidcraft:simulation_timescale`, one
varint of thousandths, validated 100–1000 on both ends) is sent to every player when it changes and
to a joining player when it is not 1.0. `ProjectileClientState` advances its clock by the same
integer accumulator and scales the frame's partial tick, and a trail point is laid per clock tick.
Nothing else on the client changes pace: every other presentation plays each authoritative event
at normal speed. The packet carries no simulation state; a client that ignores it draws the same
authoritative positions with worse extrapolation between them. This is a new network contract,
which is part of why this record exists (ADR-0002 D8).

## Rejected options

- **Sleeping the server thread / lowering the server tick rate.** Slows the developer, chat,
  networking and chunk loading, which is exactly what the request excludes.
- **Slowing selected systems** (scenario steps, weapon cadence) individually. Inconsistent by
  construction — any system left out runs at full speed against the rest — and every system would
  need its own time source.
- **A separate "sim tick" counter that ignores the server tick.** Loses the identity at 1.0 and
  breaks stamps taken between steps by consoles.
- **Rescaling actuator forces.** See D3.
- **Scaling every client presentation clock.** Beam fades, shield flashes and sparks are one-shot
  reactions to a committed event and read correctly at normal speed; only the projectile store
  interpolates *between* authoritative samples, which is what breaks when they arrive slower.

## Measurements

Live, on one dedicated server and one development client under Xvfb (4 vCPU container, software
GL), `scripts/combat-scenarios-live.sh dogfight`, wall-clock seconds from the player's command to
the outcome line, and from `Raider arrived` (the end of staging) to the outcome:

| Run | Scale | Command → outcome | Engagement | Voidcraft ticks (`status`) | Client frame p50 / p95 |
|---|---|---|---|---|---|
| baseline server | 1.0 | 62 s | 48 s | 1289 | 49.7 / 105.6 ms |
| final code, run 1 | 0.25 | 219 s | 202 s | 1112 | 43.6 / 65.1 ms (whole session) |
| same server, run 2, after `timescale 1` | 1.0 | 57 s | 49 s | 1226 | — |

The engagement took 4.1× as long at 0.25. The whole run took 3.5×, because staging — surveying and
force-loading the arena, and Valkyrien Skies assembling two ships — is world work on the server
clock, not simulation. Staging still counts Voidcraft ticks, but it waits on the world and not
on the tick count. The Voidcraft tick count differs between runs because real-time hull motion
moves the Resolute differently: 16.9 m and 17.8 m from start at 0.25 against 14.0 m and 14.8 m at
1.0. Both 0.25 runs, and both 1.0 runs, needed two finishing volleys. An earlier 0.25 run on the
code before D5 was 212 s. Returning to 1.0, stopping, restarting the scenario and stopping it again
passed every cleanup check the script makes: no ship, no forced chunk, and the cleanup line on both
stops. The client logged two `simulation_timescale` packets (0.25, then 1.0).

In-process (`TimescaleScenarioIntegrationTest`, fake adapter):

- With hull motion held to the step, the dogfight took 1433 steps at both scales: 1433 server ticks
  at 1.0 and 5732 at 0.25. Every beat was identical.
- With real-time hull motion it took 1433 server ticks at 1.0 and 4344 at 0.25 (1086 steps), with
  two finishing volleys instead of four.
- The ambush took 1266 server ticks at 1.0 and 2532 at 0.5. Damage control took 571 and 1142.
- Each reached the same outcome through the same step sequence.

## Independent review

Two reviewers ran in separate agent contexts from the implementer, with different briefs. Both
were the same model family as the implementer; no cross-model review was done. ADR-0002 D8's text
asks for cross-model review on a change to D2. `AGENTS.md` records that it is not required unless
the repository owner asks, so this record says plainly that it did not happen.

- **Brief A: where Voidcraft time and server or wall time meet.** It found no server-side time
  defect.
  - It found that client projectile tracks raced ahead and snapped back, and at ≤0.125 blinked out.
    Fixed as D5. The fix was re-verified by `ProjectileClientStateTimescaleTest`, which fails with
    the fix removed, and by the final live run.
  - It found that per-tick command budgets become per Voidcraft tick, and that a contact's
    displayed age mixes units. Both are now documented.
  - It found an unused `DevCommandGatewayImpl` constructor that built an orphan clock. Removed.
  - It confirmed several things are fine: the 1.0 path is unchanged; console stamps equal the next
    step's tick; the residency keep-alive, the physics ring and the ingest rules tolerate slower
    steps; and a second world in the same JVM starts clean.
- **Brief B: the physics contract, tests and docs.** It confirmed the D3 bridge claims and the
  helm stability claim, and corrected the gain figures quoted here.
  - It found that the held-motion scenario test could not detect a system reading the wall clock.
    The class javadoc now says so.
  - It found that no test covered D2's translation. Every server tick in
    `TimescaleScenarioIntegrationTest` now checks that `clock.simulationTick(serverTick)` equals the
    tick of the next step, and `BridgeStationBridgeClockTest` checks the console path.
  - It found that no case overflowed the physics result ring. A 0.1 real-time dogfight now does.
  - It found that the docs described a console press between steps as stamped with the *last*
    step's tick, when it is the next. Corrected.
  - It found that "two volleys instead of four" was printed but never asserted. The docs no longer
    quote it as a rule.
  - It found that the live script's checks failed at scale 1. Fixed.

All fixes were re-run: the targeted tests, then `./gradlew build` and the gates listed in the
pull request.

## Consequences

- A slowed fight is the same fight when nothing depends on hull motion, and a nearby one — same
  verdict, same production systems — when something does. `TimescaleScenarioIntegrationTest` pins
  the step-for-step half with hull motion held, and the verdict half with it in real time.
- Client presentation derived from authoritative events plays at normal speed; events arrive
  further apart. Replication also runs on steps, so readouts refresh less often while slowed.
- Any future stamp taken outside the pipeline must go through the clock's translation.
- Per-tick budgets (station bus submissions, helm commands) are per Voidcraft tick, so a slowed
  console accepts proportionally fewer presses per real second.
- A contact's displayed age adds a client-tick count to a server Voidcraft-tick age, so it reads
  high between Science reports while slowed. Presentation only; left as documented.
