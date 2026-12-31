# Physical orbit entry: live evidence (ADR-0181)

ENTER ORBIT flown as an interception with real Minecraft clients: Earth, Luna and Mars, and the refusals. Each run is a
dedicated server and **two real clients** under Xvfb: PlanetA (`:86`) is aboard and photographs the bridge, and
PlanetB (`:85`) watches from outside in spectator mode. The run is driven by `scripts/planet-intercept-live.py`. The
client witness is `InterceptClientWitness.java.txt`, which is copied in for the run and removed afterwards.
`scripts/planet-intercept-judge.py` judges each run from the server's own lines. It prints PASS or FAIL for each
assertion.

Commands, one boot each (two clients and a server holding a fourth dimension do not fit this container's 16 GB at
once: a run of all three bodies had its server killed by the memory cgroup after Mars crossed):

```
python3 scripts/planet-intercept-live.py --bodies earth --no-refusals
python3 scripts/planet-intercept-live.py --bodies luna  --no-refusals
python3 scripts/planet-intercept-live.py --bodies mars  --no-refusals
python3 scripts/planet-intercept-live.py --bodies ""          # the refusals only
python3 scripts/planet-intercept-judge.py <run dir> --bodies <body> [--refusals]
```

Each run writes to `build/reports/runtime/planet-intercept/`. What is kept here, for each body: `rig.txt` (every line
the rig recorded), `judge.txt` (the verdicts), `server-planet.log` (the server's `PLANET-INTERCEPT`, `PLANET`,
`PLANET-EVIDENCE` and `PLANET-COST` lines) and five frames at 960 px. `*-A-*` frames are PlanetA's Helm view with the
approach line. `*-B-*` frames are PlanetB's view of the hull and the body. `*-A-arrived` is taken after the handoff.

Run on Linux only (2026-12-23), against commit `01ded0d9`. Rendering is Mesa's software renderer, so no frame time
is recorded.

## Results

| Body | Judge | Set at rest | Solves | Peak speed | She flew | The body came | Crossing |
|---|---|---|---|---|---|---|---|
| Earth | 24/24 | 3,000 m outside a 191.4 km line, 240 s ahead | 510 | 29.8 m/s | 5,345 m | 199,201 m | after 287 s, 42,020 m above the chart against a 46,400 m line |
| Luna | 24/24 | 1,200 m outside a 1.32 km line, 120 s ahead | 182 | 28.4 m/s | 1,829 m | 73,791 m | after 128 s, 10,631 m against 12,653 m |
| Mars | 24/24 | 3,000 m outside a 101.8 km line, 240 s ahead | 434 | 34.9 m/s | 5,363 m | 137,787 m | after 255 s, 23,312 m against 24,686 m |

In every run, all of the following held:
- The hull started at rest. The interception was solved against her own thrust: 1.99 m/s² planned, half of the
  3.97 m/s² she can make along her bow.
- The INTERCEPT autopilot flew every solve. Her space position never jumped: the fastest change between samples
  matches her own speed.
- The capture line closed on her because the body moved, not because she was moved.
- She was handed over once, from where she was, inside the capture line: one native move, the crew aboard and their
  inventory unchanged. PlanetA's client ended in the body's surface world.
- Her power network served her engines from the request to the crossing (gen 4,096 W, about 1,546 of 1,800 W
  allocated).

**Refusals** (`refusals/`, 10/10):
- **A fixture plate with a Helm console and no thrusters** is refused INCAPABLE and stays in space.
- **An Endeavour parked beside the Sun** at x = 0 takes 33 heat strikes. Her generation goes to 0 W, and her entry is
  refused INCAPABLE.
- **An Endeavour whose 50 engine and thruster blocks are destroyed 30 s into her approach.** The approach ends by name
  ("her thrusters give 0.000 m/s²: she cannot fly the interception"). She coasts on in space and is not carried into
  orbit.

## What the live runs found, and what was changed for it

Each of these failed live before it was fixed. Each fix was re-verified by the run that then passed:

1. **The Sun.** The first spawns were at x = 0, where the Sun's heat killed the reactor. That is now the scorched
   refusal case, and every other run spawns at x = 700,000.
2. **The main engines did not count at rest.** A ship at rest has no demand along her mains' axis, so the last solve
   excluded them. The capability now admits her committed engines against a bow burn
   (`HelmSystem.interceptAcceleration`).
3. **The aim and the capture cube.** The plan aimed 15% inside the inscribed sphere, which a passing cube overreaches
   by up to 41% sideways. Reachable hulls were refused as "25 km" or "59 km" away. The plan now aims at the cube's own
   surface along her ray.
4. **The course keeper.** The developer request's Helm seat closed without offering its course to the course keeper,
   so INTERCEPT was released (CONTROL_LOST) before she moved, and she was captured standing still.
5. **A rig fault.** The rig asked for Earth on every body. It now names the body, and the judge refuses a request or
   solve for another body.
6. **A stop where a pass was planned.** The solver plans a pass: be inside the line when it comes, at any speed. The
   autopilot flew it as a GOTO, braked to stop on the aim with reverse thrusters of 0.1 m/s². She was held to 25 m/s,
   and Luna's 1.3 km line passed her 600 m away. The leg is now paced to the solved crossing's time.
7. **The spinal cone.** The pass still crawled. A demand 15° or more off her bow excludes every spinal main engine
   (ADR-0014), and the stick asked for lateral thrust, so she burned on her small thrusters at 0.7 m/s². A pass now
   turns her bow onto the burn and trims inside the cone. The aim stands at her own height. Of the crossings in the
   30 s after the earliest she can reach, the solver takes the one with the most slack.

## What this does not show

- **Power draw rising with the burn.** Voidcraft's power model charges an operational actuator a fixed draw
  (Issue #271) whether or not it fires, so the allocation does not change during the burn. What is shown is that the
  network served the engines throughout, and that a hull without power cannot enter orbit.
- **Windows.** This work adds no file, process or socket code, but nothing here was run on Windows.
- **The warp arrival's orbit entry** (ADR-0181 D6) was not flown live in these runs. In process,
  `WarpSystemJumpTest` checks where the jump drops out: beyond the capture cube's corners, plus a lead, on the body's
  track. It also checks which entry the arrival asks for (`WarpPlanetEntry`). The arrival hook submits that entry from
  the seated pilot's own Helm console (`submitAsHelm`), so it reaches the same `PlanetTransitionHandler` and INTERCEPT
  autopilot as a pilot's press.
- The older smokes `scripts/planet-transition-smoke.py --production` and `scripts/endeavour-planet-smoke.py` have
  insertion steps that ENTER ORBIT no longer performs. They were not re-run.
