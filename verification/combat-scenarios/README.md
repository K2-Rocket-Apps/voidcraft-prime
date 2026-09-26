# One-command combat scenarios — verification record

This is the record for [ADR-0058](../../docs/decisions/0058-one-command-combat-scenarios.md).
The player guide is [`docs/quick-combat-scenarios.md`](../../docs/quick-combat-scenarios.md).

## What was run

| Scenario | Live run | Result | Recording |
|---|---|---|---|
| `dogfight` | `scripts/combat-scenarios-live.sh dogfight --stop-restart` | **COMPLETED twice from one server**: first start → outcome in 63.8 s; stop; second start → outcome in 63.5 s; stop. All 8 script checks pass | [`dogfight.mp4`](dogfight.mp4) (first fight, 72 s) |
| `ambush` | `scripts/combat-scenarios-live.sh ambush` | **COMPLETED** in 68.9 s. All 3 checks pass | [`ambush.mp4`](ambush.mp4) (78 s) |
| `damage-control` | `scripts/combat-scenarios-live.sh damage-control` | **COMPLETED** in 36.9 s. All 3 checks pass | [`damage-control.mp4`](damage-control.mp4) (45 s) |

These are the runs on the final code (branch head). The same three had already passed once each on
the code before the last review round, and the dogfight's stop-and-restart twice; the evidence here
replaces those.

Each run uses one dedicated server (flat world) and one development client (`Watcher`) under Xvfb.
The client types exactly one chat command, `/voidcraftdev scenario <name>`, through the same call the
chat screen makes on Enter. After that the scenario is driven by the server's scenario manager alone.
The script's only other server-console input is `op`, `time set noon` and `gamerule doDaylightCycle
false` before the command, and read-only `scenario status`, `ship list` and `forceload query` after
it. `--stop-restart` also sends `scenario stop` and a second `scenario <name>` from the client. The
script's checks read the server's own log. [`live-runs.txt`](live-runs.txt) holds every beat, the
status, the cost lines, the checks and the client's measurements from the three runs above.

`ScenarioWitness.java.txt` is the client harness. The script copies it into the client source tree
for the run and restores the tree on exit. It types commands and counts frames and bytes; it never
presses anything in the fight.

The in-process half runs on every `./gradlew build`:

- `DogfightScenarioIntegrationTest`, `AmbushScenarioIntegrationTest` and
  `DamageControlScenarioIntegrationTest` fight each engagement on the full production composition
  over the fake adapter. They assert the outcome and the intermediate beats, then stop and assert
  that nothing is left: no force-load, pad, ship, open seat, roster entry, scoped claim, damage watch
  or round in flight. The dogfight then starts a second run.
- `ScenarioFrameworkTest`, `ArenaSurveyorTest`, `ScenarioCrewRosterTest` and `ScopedDamageClaimsTest`
  cover lifecycle, watchdogs, refusals, cleanup reporting, the survey and the claim policy.

## What the live runs showed

- **Dogfight.**
  1. The Resolute slides 15.5 m on the ice under a Helm burn.
  2. Its sensors take the raider from BASIC to DEEP in about 11 s. It locks, and its spinal mount
     collapses the raider's starboard shield (288 → 0).
  3. The raider locks back. Its spinal mount collapses the Resolute's port shield (192 → 0) and cuts
     two conduits. Two thrusters go `POWER_STARVED` and `PROPULSION_OFFLINE` is raised.
  4. Damage control repairs both conduits through `RepairSystem`, and power is restored.
  5. On volley 2 the Resolute's torpedo destroys both of the raider's warp cores.
  6. The raider's gunner then fires the capacitor's last stored charge. The next Fire is rejected
     `INSUFFICIENT_RESOURCE`, the contact ages out, and Launch is refused `NO_DESIGNATION`.
  7. Both stops close 6 seats and revoke 2 scoped claims. `ship list` then answers
     `no active ships`, and `forceload query` answers `No force loaded chunks were found`.
- **Ambush.**
  1. Three ships are built in the one arena.
  2. Both raiders plot, designate and lock the Warden, then fire together. The ambush-proof step
     attributes committed hits to each raider through the damage cause: Raider A hit the PORT shield
     with 2 shots through to the hull, and Raider B hit PORT with 1. Two rounds were in flight at
     once.
  3. The Warden locks and hits Raider A.
  4. She changes target with Next Target (`TARGET CHANGE - Raider A to Raider B`) and locks B, while
     both raiders keep launching; 3 rounds were in flight at once.
  5. Her third salvo destroys both of Raider B's cores, and Raider B is disabled as in the dogfight.
     Both raiders struck the same PORT region, and the outcome says so.
- **Damage control.**
  1. The raider's first beam collapses the port shield, breaches Deck 6 and cuts two conduits.
     `HULL_BREACH`, `DECOMPRESSION` and `PROPULSION_OFFLINE` are raised, and 2 thrusters are starved.
  2. Damage control works 12 orders: the 2 conduits, then hull seals.
  3. Forward is pressed and drained, and both repaired thrusters take throttle.
  4. The Resolute locks the raider and her return fire destroys 38 of its blocks.

## Measurements (live, this host)

The host is a 4-vCPU cloud container, with the client on llvmpipe software rendering under Xvfb at
1280×720. These are evidence, not a benchmark, and ADR-0003's gates are unchanged.

| | Dogfight run 1 | Dogfight run 2 | Ambush |
|---|---|---|---|
| Scenario controller per tick (excludes staging): p50 / p95 / p99 / max | 0.22 / 1.50 / 6.45 / 47.6 ms | 0.15 / 0.60 / 2.17 / 7.6 ms | 0.21 / 1.77 / 7.32 / 54.3 ms |
| Staging (survey, pads, assembly, fitting; 13–18 ticks in all): max | 803 ms | 232 ms | 878 ms |
| Whole server tick during the run: p50 / p95 / p99 / max | 12.5 / 41.5 / 155.0 / 821 ms | 9.8 / 24.0 / 60.9 / 2177 ms | 16.7 / 47.2 / 158.2 / 1045 ms |
| Observer bandwidth, all traffic: mean / p95 bytes per second (whole recording) | 8,429 / 14,716 | (same recording) | 11,469 / 17,315 |
| Observer bandwidth, Voidcraft channels: mean / p95 B/s (seconds with traffic) | 225 / 438 (11 s) | (same recording) | 294 / 703 (17 s) |
| Client frame time: p50 / p95 / p99 | 82 / 178 / 284 ms | (same recording) | 87 / 182 / 288 ms |

Damage control: controller 0.16 / 3.43 / 9.13 / 169 ms, staging max 979 ms, server tick
12.9 / 53.0 / 590.6 / 1043 ms, Voidcraft channels 201 B/s mean.

The staging ticks are one-off hitches: the survey's force-load, the engine assembling a plate, and
committing a 7,200-block raider in one plan. The worst whole-server ticks coincide with them.
Across a whole engagement the controller costs a fraction of a millisecond per tick. Its p99 and max
come from camera cuts (which teleport a spectator and make the server send chunks) and from
step transitions that read several registries in one tick.

## What was not proven

- No person other than the author has run the scenarios, and none in a survival world with builds
  nearby. The survey's refusals are exercised in-process (`ArenaSurveyorTest`,
  `ScenarioFrameworkTest`); live, the arena was always a flat superflat world.
- The camera's closeness is bounded by Valkyrien Skies' default 128 m load distance: the
  ships are about 70 m away in every cut, which is small on screen. Raising `shipLoadDistance` would
  allow closer shots; the scenarios do not change server configuration.
- The damage-control run was recorded once and the ambush once. Earlier dogfight runs failed twice
  before the raider's plant was moved onto its measured centre of mass; ADR-0058's Findings record
  why.
- The client ran on software rendering, so its frame times say nothing about a player's hardware.
