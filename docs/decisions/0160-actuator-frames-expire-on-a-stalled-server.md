# ADR-0160: Actuator frames expire on a stalled server, and the Helm flies on what the body does

- **Status:** **Accepted**, 2026-11-07.
- **Owning request:** [Issue #599](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/599), Strake-sized and larger
  ships violently launched, crew left behind.
- **Amends:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md) D3 and [ADR-0006](0006-ship-api-coordinate-lifecycle-and-error-model.md)
  D7, which hold the newest actuator frame in the mailbox until the game thread replaces it and apply it on every
  physics step; and ADR-0002's rule R6 as [ADR-0014](0014-placement-aware-propulsion-and-control-allocation.md) D6
  consumes it, under which a result produced under an older actuator set never became the kinematics the Helm flies
  on (D5 below).
- **Developer guide:** [`docs/dev-commands.md`](../dev-commands.md) ("Ships launched by a stalled server").
- **Verification:** `VsActuatorFrameExpiryTest`, `VsFlightRecorderTest`,
  `PhysicsResultIngestorTest.perTickActuatorDamageKeepsTheObservationFresh` (every build); `scripts/ship-launch-repro.sh`
  with `LAUNCH_MODE=stall` on a dedicated server, judged by `scripts/ship-launch-judge.py --stall`, with the limit on
  and off in the same build; see [`verification/issue-599-ship-launch/`](../../verification/issue-599-ship-launch/README.md).

## Context

Voidcraft hands each ship's net wrench to Valkyrien Skies' physics thread through a one-slot mailbox
(`ActuatorMailbox`). The game thread writes a frame in P10 every tick; the physics callback reads the newest frame on
every physics step without consuming it, because a thruster held for a tick must act on all three of the tick's 60 Hz
steps. ADR-0002 D3 and ADR-0006 D7 say the frame is applied "until the game thread replaces it".

Valkyrien Skies 2.4.11 does not tie its physics thread to the server thread in its default configuration:
`PhysicsThreadSettings.synchronizePhysics` defaults to false (read from the pinned jar's bytecode), and the physics
stage only waits for the game when it is set. So when the server thread stalls (a chunk-generation burst, an autosave,
a collection, a ship being built), the physics thread goes on stepping every ship under the last frame it was given.

A Helm frame is feedback. Weight support plus a climb, a burn or a turn, computed from the velocity the hull had one
tick ago. Applied open-loop for seconds, it is plain acceleration that nothing corrects. And the crew are entities moved
on the stalled server thread, so the hull moves under them while they stand still.

Measured on a dedicated server (Issue #599's harness, `/voidcraftdev stall 3000`):

| Hull, moment of a 2.5 s stall | Limit off (old behaviour) | Limit on (this ADR) |
|---|---|---|
| Endeavour, Up just pressed | vy +5.1 → +20.2 m/s, +20.1 m above coasting | vy +3.5 → +3.4 m/s, −0.2 m |
| Endeavour, hovering | no change | no change |
| Endeavour, held down on the ground | no change | no change |
| Strake, Up just pressed | vy +0.5 → +2.1 m/s (her lift is only ~1.06 g) | vy +0.32 → +0.32 m/s |
| Strake, hovering / on the ground | no change | no change |
| Tempest, 4.6 s stall as Up was pressed | vy +5.2 → +35.6 m/s, +69 m above coasting, then on to y = 161 | see the verification README |

The Tempest has 1.67 g of lift (4.18 GN against 2.51 GN of weight), so a stale climb frame has 6.7 m/s² to spare;
the Strake's lift is about 1.06 g, which is why she gains least from a stale vertical frame. Stalls of that length occur
in this project's own runs (16.7 s while a Tempest was built beside a flying hull, 2.6 s while a second Strake was
spawned beside the first) and in the owner's: their 2026-11-07 integrated-server log, the session in which a Tempest
was launched, holds a 34.5 s stall while a Bastion was spawned beside her (`Running 34494ms or 689 ticks behind`,
Valkyrien Skies warning `Too many game frames in the game frame queue` every second for 50 s before it) and then 5 to
16 s stalls every twenty seconds for six minutes while she was under fire, breached and decompressing. The owner names
fitting cores, shields and weapons, firing, flying, and turning reactors off; every one of those makes a capital hull's
server work, and the stalls, longer.

The owner's Bug Recorder report `2026-11-07_151120` (Issue #607's recorder; integrated server, Windows, render distance
32) pins one launch to its moment. A Bastion and a Tempest were spawned side by side and ENGAGE ALL ordered aboard both
(steps 9 and 17), and Valkyrien Skies warned `Too many game frames` for 75 s. At the Tempest's Helm the owner pressed
Up (402 s; their recorded height went from 199.8 to 262 m by 426 s, the commanded climb), Forward (427 s) and Pitch
Down (430 s and 434 s, applied). From 436.5 s the server advanced 17 ticks in about 22 s (`server.tick` mean 1010 ms,
max 5284 ms; the log's `Running 17920ms or 358 ticks behind`), and the owner's next position, at the mark, was 780 m
away and 160 m lower. The frame for those 18 s was Forward with Pitch Down under hover: forward thrust and pitch-down
torque, applied open-loop by the physics thread while the owner, moved on the stalled server thread, stayed put.

## Decision

### D1. A frame is applied in full for a bounded number of physics steps

`VsActuatorFrameExpiry` counts, per engine ship, the physics steps the current frame version has been applied. A
frame is applied in full for at most `-Dvoidcraft.actuatorFrameSteps` steps, default **15**: a quarter of a second at
60 Hz, five game ticks. A server that keeps up replaces the frame every three steps, and the busiest live run measured
a frame 103 ms old. Steps, not wall time, are counted, because steps are what integrates the command: a physics thread
catching up after falling behind also integrates an old command.

### D2. An expired frame holds her weight, brakes her spin, and does nothing else

Past the limit the physics callback applies `holdWorldUp`. That is the part of the expired frame's own force along
world up, capped at her weight (mass × the dimension's gravity), at her centre of mass, as a world force. The maneuver,
the climb and the turn are dropped, so she coasts on the momentum she had and does not fall. The hold is never more
than the frame delivered upward, so it invents no thrust. In `voidcraft:space` there is no weight and the hold is zero.
The next frame the game thread publishes is applied in full at once.

It also applies `brakeSpin`: a torque in model axes against her angular momentum, enough to stop her spin within the
step (−I·ω/dt) and never larger in magnitude than the expired frame's own torque. Dropping the frame's torque stops a
held turn command from spinning her up, but a hull caught mid-turn keeps the spin she had, and a capital hull has no
aerodynamic damping (ADR-0082). The owner's launch began as a pitch-down: "it bugged out, flipped, then it just went
into the air". Live, on the Tempest (`LAUNCH_MODE=owner`: Up, Forward, Pitch Down, then an 18 s stall), with the
limit off she turned 31° in the first 2.6 s of the stall with her spin rising from 0.01 to 0.41 rad/s under the held
pitch torque (1.43×10¹¹ N·m), before Valkyrien Skies froze her at the edge of the loaded chunks; with the limit on and
no brake her applied torque was zero and her spin held at 0.045 rad/s, still 46° over 18 s and a roll-over at the
Helm's own pitch rate. A frame with no torque (a balanced hover) brakes nothing, and its spin is small.

### D3. It is observable and can be switched off

Every expiry is logged at WARN on the game thread once the next frame arrives: `Issue #599: actuator frame v… for
ship#… was not replaced for … ms … held her weight and braked her spin, for … more steps`. `-Dvoidcraft.actuatorFrameSteps=0`
restores the unbounded hold, which is how the before half of the table above was measured in the same build.

### D4. The instruments stay

`VsFlightRecorder` (`-Dvoidcraft.flightTrace=true`), `/voidcraftdev stall <ms>` and `scripts/ship-launch-repro.sh`
with its judge are kept as developer tooling (see the developer guide). The recorder subtracts Voidcraft's applied
force, gravity and Valkyrien Skies' own drag and lift (read from the ship's `DragController`, before its ×10
multipliers) from each step's velocity change, so the residual is contact and solver alone.

### D5. The Helm and propulsion fly on what the body does, not on what R6 accepted

`PhysicsResultIngestor` keeps, beside the last *accepted* result, the last *observed* one: the newest result that
passed every rule but R6 (epoch, activity, ordering, plausibility, finiteness, each checked as before), and
`FlightTickDriver` binds the Helm and propulsion to it and records it as the Helm's kinematics sample. R6 itself is
unchanged: it still meters and discards what a stale-generation result says about the actuators.

Why: a result's pose and velocity are what the body is doing, whatever her actuator set; R6 is about the set. The set's
generation advances whenever an actuator's health, operating state, placement or extension changes. Weapon damage
(P7) and a hull fire (`HazardSystem`, up to 16 components a tick, one hit point each, committed in P8) change it after
P6 has solved, so the frame P10 publishes carries the old generation and every result echoing it is stale at the next
P1. While a fire burns on a thruster that is every tick. `PhysicsResultIngestorTest` pins it: a hull flying at 1 m/s
catches fire on a thruster, and over the next 29 ticks R6 accepts the results of the fire's first tick and nothing
after, so the Helm flew on 2 m/s while she did 30. A frozen velocity is an open-loop command for as long as the fire
burns: hover's climb term on a frozen sink of 5 m/s is 4 m/s² upward, held, and attitude hold steers on a frozen
orientation. That is the same open-loop launch as D1, with no stall needed.

## What this does not settle

The owner's report names the Strake, Tempest, Bastion and Cosco and never the Endeavour. A stale frame lifts any hull
with lift to spare (the Endeavour and the Tempest both, measured), so size is not what makes the defect; what the
owner's hulls have that the Endeavour does not is the stalls: building, fitting and fighting a 200,000-block hull costs
the server seconds a time, and a hull fire has more thrusters to burn. No live run here reproduced D5 end to end (a
fire on a thruster of a hull in flight); its evidence is the unit test above. Still open, and not claimed:

- The size line the owner drew. Every hull reported is over Valkyrien Skies' collision-LOD threshold (`lodDetail`
  8,192 voxels: Strake 10,791 blocks, Tempest 243,709, Cosco about 1.18 million), and every hull never reported is under
  it (Endeavour 2,373, drone 917). What the native solver does with that setting cannot be read from the jar, and no
  run here has compared `/vs lod 0` with the default; none of this issue's runs of the Strake and Tempest (flight,
  landings, ramming, fire) showed a contact impulse that added energy beyond a landing's bounce.
- Explosions. Valkyrien Skies pushes a ship with every ray of a vanilla explosion that ends on one of her blocks
  (500,000 N × max(0.5, 1 − r/d) × max(0.1, r/4) a ray, from `MixinExplosion`), once in the world and once in her
  shipyard. A torpedo that strikes terrain detonates as a vanilla explosion (`FabricWorldBlockImpact.explode`). Voidcraft's
  warheads are radius 2 to 6, about 5 m/s at most on a Strake.

## Consequences

- A hull the server stalls under coasts instead of accelerating, and her crew keep their footing.
- Under a server running below about 12 TPS a frame expires between ticks and the hull alternates between flown and
  held. Each expiry is logged, so that is seen rather than felt.
- The physics callback does a little more work per ship per step: one map lookup and, on expiry, one rotation.
