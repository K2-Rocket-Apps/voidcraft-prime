# Issue #599: hulls launched into the sky

[Issue #599](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/599),
[ADR-0160](../../docs/decisions/0160-actuator-frames-expire-on-a-stalled-server.md). Every run below was a dedicated server
started by `scripts/ship-launch-repro.sh` on a 4-CPU, 15 GB container (OpenJDK 17.0.20, Valkyrien Skies 2.4.11,
software rendering for the one real client), with the physics-step recorder on (`-Dvoidcraft.flightTrace=true`). The
logs are not committed (each is 0.3 to 3 MB); rerun the commands to reproduce them under
`build/reports/runtime/ship-launch/`.

## What was ruled out, and how

| Run (`LAUNCH_MODE`, hulls) | What it did | Result |
|---|---|---|
| `programme`, Endeavour and Strake | climb, cruise, land holding Down, scrape forward on the ground, pitch down into the ground, a 95 m free fall with support off | No step's velocity change went unexplained by more than 2 m/s beyond a landing |
| `soak` (fixed recorder), Strake, Endeavour, drone, 15 min | seeded random Helm presses, ENGAGE ALL on and off, saves | 16 incidents, every one a landing or a collision: speed lost, or (drone struck by the Endeavour) momentum conserved, 6.75×10⁶ lost against 7.0×10⁶ gained |
| `fire`, Strake hunted by a Strake with ENGAGE ALL PURSUE, headless and with a real client riding the target | hovering, landed with Down held, hovering again, 90 s each, under fire (her mass fell from 10,977,500 to 10,794,521 kg) | No launch. The rider stayed 6.36 m above her centre at every one of 29 checks |
| `ram`, Strake rammed by a Strake, aloft and on the ground | Forward into her stern for 24 s | Equal and opposite 8.68 m/s changes (equal masses), heights unchanged |

The recorder's residual is the velocity change Voidcraft's force, gravity and Valkyrien Skies' own drag and lift do not
explain. A hull at rest on the ground reads 0.1667 m/s a step, which is g·dt, the ground carrying her weight.

## What launches a hull: a stalled server (D1, D2)

`LAUNCH_MODE=stall` holds the server thread with `/voidcraftdev stall <ms>` at chosen moments.
`-Dvoidcraft.actuatorFrameSteps=0` is the old behaviour in the same build.

| Hull, stall | Limit off | Limit on (default 15 steps) |
|---|---|---|
| Endeavour, 2.6 s, Up just pressed | vy +5.1 → +20.2 m/s, +20.1 m above coasting | vy +3.5 → +3.4 m/s, −0.2 m |
| Endeavour, hovering, on the ground, falling with support off | unchanged, unchanged, falls under gravity | unchanged |
| Strake, 2.6 s, Up just pressed (pre-fix build) | vy +0.5 → +2.1 m/s (her lift is about 1.06 g) | vy +0.32 → +0.32 m/s |
| Tempest, 4.6 s, Up just pressed | vy +5.2 → +35.6 m/s, +69 m above coasting, on to y = 161 | rerun pending with the corrected timing (below) |

Commands:

```bash
LAUNCH_TAG=stall-before LAUNCH_MODE=stall LAUNCH_SHIPS="endeavour strake" LAUNCH_EXTRA_JVM="-Dvoidcraft.actuatorFrameSteps=0" scripts/ship-launch-repro.sh
```

```bash
LAUNCH_TAG=stall-after LAUNCH_MODE=stall LAUNCH_SHIPS="endeavour strake" scripts/ship-launch-repro.sh
```

```bash
LAUNCH_TAG=stall-tempest-off LAUNCH_MODE=stall LAUNCH_SHIPS=tempest LAUNCH_STALL_MS=5000 LAUNCH_EXTRA_JVM="-Dvoidcraft.actuatorFrameSteps=0" scripts/ship-launch-repro.sh
```

The first Tempest run with the limit on pressed Up and stalled in the same server tick (the console queue ran both), so
no climb frame had been published before the stall: that leg proved nothing and the harness now waits 1.5 s.

## What blinds the Helm: a changing actuator set (D5)

`PhysicsResultIngestorTest.perTickActuatorDamageKeepsTheObservationFresh` takes a hit point off a thruster after P6
every tick, as a hull fire does: R6 accepted the fire's first tick and nothing after, so the old binding flew on
2 m/s while the body did 30. No live run reproduced this end to end.

## The owner's bug recording

Bug Recorder report `2026-11-07_151120` (not committed; the owner's machine). Helm buttons on the Tempest: 12 Up at
402 s, 10 Forward at 413 s and 427 s, 80 Pitch Up at 416 s, 81 Pitch Down at 430 s and 434 s (applied), then thirteen
more Pitch Down presses at 436 to 438 s, refused `WRONG_CONTEXT` or superseded as the owner was no longer at the console.
From 436.5 s the server advanced 17 ticks in about 22 s (`server.tick` mean 1010 ms, max 5284 ms; `Running 17920ms or
358 ticks behind`), and the owner's position at the first mark was 780 m away and 160 m lower. `LAUNCH_MODE=owner`
replays that on a Tempest: Up, Forward, Pitch Down, then an 18 s stall.

## The owner's log

The owner's integrated-server log of 2026-11-07 (not committed) shows the Tempest held on her drydock clamps, a Bastion
spawned beside her, Valkyrien Skies warning `Too many game frames in the game frame queue` every second for 50 s, a
34.5 s stall, the clamps letting her go on "the first thrust published for her", and then 5 to 16 s stalls every
twenty seconds for six minutes while she was under fire, breached and decompressing. The log does not say what took
her Helm: only the Helm and a tractor publish thrust (`PropulsionSystem`, `ExternalWrenchSource`).
