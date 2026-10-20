# VOIDCRAFT PRIME

Voidcraft Prime is a mega-scale multiplayer starship simulator built inside Minecraft. Its ships are not menus
or health bars: they are moving, multi-deck block structures whose propulsion, power, atmosphere, shields,
weapons, sensors, damage, and crew workflows affect one another.

A hit is a chain of physical and operational consequences. A torpedo strikes a directional shield, penetrates
armour, removes hull blocks, opens a compartment to vacuum, severs a conduit, depowers a maneuvering
thruster, changes the ship's real force and torque envelope, raises local alarms, and gives Damage Control a
physical repair task. The bridge reports those real failures to the crew.

> **Current status — Phase 11 complete in the live tick; Phase 12 space is an uncomposed prototype.** Ships
> fly, power runs, shields absorb and collapse, weapons fire and destroy blocks, airlocks cycle, sensors find
> contacts, and two ships can fight a whole engagement with a real client connected. Space, planets, warp, NPC
> crew, and enemy AI are **not** built. `VISION.md` is the canonical progress tracker and its per-system
> checkbox is the authority on what is implemented, partial, or planned; this README summarises it.

## What exists today

Roughly 530 commits, 110 architecture decision records, 2,756 Java files under `modules/`, 843 test classes,
95 registered `voidcraft:` blocks with their client assets, and 18 named server-to-client replication channels.

| System | State | Evidence |
|---|---|---|
| Ship identity, Ship API, VS adapter, block placement | Implemented and composed | ADR-0006/0007/0008; `scripts/dev-ship-spawn-smoke.sh` |
| Component registry, incremental discovery, spatial index | Implemented and composed | ADR-0009/0010; 25,000-placement convergence fixture |
| Thrusters, main engines, force/torque, control allocation | Implemented, block-placed and fixture-authored | ADR-0011/0014/0046; `scripts/block-built-flight-smoke.sh` |
| Power conduits, generation, storage, allocation, breakers | Implemented, block-placed | ADR-0012/0016/0047; `scripts/power-block-flight-smoke.sh` |
| Reactors, heat, coolant, overload, recoverable cascades | Implemented | ADR-0017 |
| Six-quadrant shields, frequency warfare, overcharge, collapse | Implemented; the full sparks/fire spectacle chain is partial | ADR-0013/0021/0022/0048 |
| Bridge stations: Helm, Engineering, Tactical, Science, Captain, Damage Control | Implemented, with a shared session/lease/permission protocol | ADR-0018/0019/0050; `scripts/station-binding-smoke.sh` |
| Beam, spinal, phaser-array weapons and the authoritative fire pipeline | Implemented and composed | ADR-0028/0029/0071; `scripts/block-built-weapons-smoke.sh` |
| Guided torpedoes, magazines, launchers, point defense | Implemented; an unpowered tube still launches (#239, named gap) | ADR-0037/0049; `scripts/torpedo-cascade-smoke.sh` |
| Physical damage, layered armour, block/component destruction | Implemented, with bounded mutation budgets | ADR-0020/0027/0054 |
| Vanilla explosion ingress (TNT, creepers) against shields and hull | Implemented; live two-ship acceptance passes | `0064-generalized-shield-damage-boundary.md`; `scripts/shield-boundary-tnt-smoke.sh`, run in CI |
| Atmosphere: compartments, pressure, oxygen, life support, breaches | Implemented and composed | ADR-0032/0033/0034 |
| Decompression forces, powered bulkheads, airlocks and pressure interlocks | Implemented; live residual client verification for the placed doors is still pending | ADR-0035/0049 |
| Damage control: fires/hazards, physical repair, emergency cabling | Implemented; no authoritative attacker claim provider yet, so combat repair fails closed as `PROTECTION_UNCONFIGURED` | ADR-0036/0038 |
| Sensors, per-observer knowledge, locks, EWAR, jamming, decoys | Implemented | ADR-0031/0039/0040/0041; `scripts/block-built-sensor-smoke.sh` |
| Tractor beams: hold, pull, push, tow, dock | Implemented | ADR-0072/0073/0081; `scripts/block-built-tractor-smoke.sh` |
| Client surfaces: combat HUD, Tactical console, tactical plot, ship alerts, viewscreens, hull camera, MSD, IFF overlay | Shipped | ADR-0045/0050/0052/0056/0061/0078/0094 |
| Component classes (light/standard/capital), capital armour | Implemented | ADR-0070 |
| Hangars, shuttles, escape pods | Implemented but **developer-gated** (`-Dvoidcraft.devCommands=true`, permission level 4) | ADR-0076; `docs/hangars-and-shuttles.md` |
| Turbolifts, artificial gravity, inertial dampers, lift engines | Implemented | ADR-0064/0075/0079 |
| Ship automation: ENGAGE ALL, PURSUE & DESTROY, return fire, autopilot, kept Helm courses | Implemented through the production station pipeline; not AI | ADR-0077/0087/0091/0093/0096/0098/0100/0106 |
| Streamed capital hulls, including the ~1.18 M-block USS Cosco | Implemented; measured tick and frame cost, before and after | ADR-0069/0082/0085/0089; `docs/uss-cosco.md` |
| Space dimension, sector lattice, celestial registry | **Prototype only.** Tested domain/persistence/replication code that nothing in `VoidcraftBootstrap` constructs, and the VS `ShipRelocationPort` is still `unsupported()` | ADR-0025 (Proposed); Issues #37/#38 |
| Planets, orbit, warp, NPC crew, enemy AI | **Not built** | `VISION.md` Phases 13–16; Issues #39–#47 |
| Cluster, realms, distributed ship/player handoff | **Proposed contracts only.** ADR-0102 accepted the repository and authority boundary plus a single-gateway experiment and the single-server Public Alpha (#335, 2026-10-04); ADR-0103/0104/0105 are Proposed with no composed runtime | `docs/architecture/ISSUE_GRAPH.md` |

Developer-only tooling — the `/voidcraftdev` command tree, the shipyard linter, and the one-command combat
scenarios — is behind `-Dvoidcraft.devCommands=true` plus permission level 4, and is deliberately not a
gameplay feature. See [`docs/dev-commands.md`](docs/dev-commands.md) and
[`docs/quick-combat-scenarios.md`](docs/quick-combat-scenarios.md).

## Core simulation principles

These have not changed since the Phase 0 decisions and are enforced by gates, not by review:

- block-built ships remain physical places that players walk through;
- ship-local position and orientation matter to flight, targeting, shields, and damage;
- simulation systems connect through explicit contracts and traceable events;
- the server owns authoritative gameplay state; clients predict and interpolate but never decide an outcome;
- large ships are simulated from changed and active state, never by scanning every block every tick;
- visual and audio feedback reports committed simulation state rather than inventing spectacle;
- human crew, automation, NPC crew, and enemy ships will use the same ship capabilities and commands;
- every failure keeps enough causal provenance that a player or developer can answer "why did this fail?".

A request names an action, never an outcome. Clients ask to fire, allocate, cycle, repair, or manoeuvre; the
server resolves what happens. ADR-0002 D5 makes that structural: adding an outcome-shaped command fails the
architecture specification rather than passing review.

## Architecture and modules

ADR-0002 D1 approves fourteen modules under `modules/`, each with a `README.md` stating what it owns and what it
may depend on. The machine-readable rule set is
[`verification/issue-2-architecture/rules/module-rules.txt`](verification/issue-2-architecture/rules/module-rules.txt);
both architecture gates read it, and a CI job fails if the directories on disk ever drift from it.

- **Eight inward modules** with no Minecraft on their classpath: `model`, `contract`, `domain`, `application`,
  `persistence`, `replication`, `diagnostics`, `adapter-fake`. Their approved edges are their Gradle `api`
  dependencies, so a forbidden edge fails in the compiler before any checker runs.
- **Six platform modules** that are source roots of the one Fabric Loom project: `adapter-vs`,
  `adapter-vs-client`, `adapter-fabric`, `adapter-fabric-client`, `client`, `bootstrap`. One Loom project
  produces one remapped mod jar. Server-side code is in the `main` source set and client-side code in `client`,
  so client-only classes stay off the dedicated server.
- `bootstrap` is the composition root: `VoidcraftBootstrap` wires every system and is the ground truth for what
  actually runs on the server tick.

The simulation runs in eleven ordered server tick phases, P0 `RECONCILE_LIFECYCLE` through P10
`PERSIST_AND_PUBLISH`, each with its own budget id and one declared over-budget policy. Replication is derived
only in P9, so a presentation event can never precede the outcome it reports.

## Minecraft and Valkyrien Skies integration

Baseline pins, all accepted in [ADR-0001](docs/decisions/0001-toolchain-vs-physics-baseline.md) and enforced by
`./gradlew verifySelectedPins`:

| Component | Pin |
|---|---|
| Minecraft Java Edition | `1.20.1` |
| Java | `17` |
| Fabric Loader | `0.17.2` |
| Fabric API | `0.92.6+1.20.1` |
| Valkyrien Skies 2 | `2.4.11` |
| VS Core | `1.1.0+cf208d8b56` |
| Mappings | Mojang official |
| Fabric Loom / Gradle | `1.10.5` / `8.12` |

All three Krunch backends (Classic, PhysX, Jolt) are supported on the qualified target, Linux x86-64 with
JDK 17; none is canonical and Classic is the effective default because it is upstream's. Windows, macOS, and
AArch64 remain unqualified.

Valkyrien Skies owns moving structures, transforms, rigid-body state, collision, and physics integration.
Voidcraft owns starship gameplay. Gameplay never calls VS APIs directly: systems depend on a Voidcraft Ship
API, and a replaceable adapter translates to VS. Both gates enforce that no Valkyrien Skies type appears in a
public signature and that VS-specific code stays on the adapter's side of the boundary. A deterministic fake
adapter backs the whole contract suite, which is why most of the test suite needs no game runtime.

See [Technology Baseline](docs/TECHNOLOGY.md) and [Architecture Plan](docs/ARCHITECTURE_PLAN.md).

## Performance and the server tick model

Performance is a design constraint, not a later phase. ADR-0003 sets scale tiers (S / L / M / Fleet), per-phase
budgets, fixtures, a replication contract, and a profiling policy; the machine-readable numbers are
[`verification/issue-3-scale-and-budgets/spec/voidcraft-budgets.txt`](verification/issue-3-scale-and-budgets/spec/voidcraft-budgets.txt).

- The service objective is Minecraft's 20 TPS: a 50 ms tick with at least 25 ms reserved for everything that is
  not Voidcraft, and a Voidcraft total that may never exceed half the tick at any tier.
- Every queue declares a capacity and an overflow policy from `COALESCE`, `DROP_OLDEST`, or `REJECT_NEW`.
  Shedding may not discard an obligation, and the first mutation plan of a tick is always admitted.
- Topology work is incremental: power, atmosphere, and component topology are cached graphs rebuilt from dirty
  regions, not per-tick block scans. After 25,000 block placements, `IncrementalDiscoveryBenchmarkTest` measures
  a settled hull examining **zero** cells on each of the next 100 ticks.
- Absent a registered `ref-server`, no absolute budget may be asserted anywhere; relative budgets and
  before/after measurements on one named host are permitted and recorded as such.

Measured costs on the four-core development VM, from ADR-0089: a capital hull's build and discovery went from
288 s to 190 s and her server tick from 22–31 ms to 13–21 ms after three fixes (a quadratic in published power
views, a synchronous whole-grid save, and breakers polling every tick). Client frame cost aboard a capital
hull is recorded in ADR-0085. These are one host's numbers, not a capacity claim.

## Networking and persistence

Six replication stream classes, each with its own reliability, ordering, overflow policy, byte share, and
entitlement source ([`docs/NETWORKING_PLAN.md`](docs/NETWORKING_PLAN.md)):

| Class | Overflow | Entitlement |
|---|---|---|
| Lifecycle snapshot | REJECT_NEW | membership + spatial |
| Durable state delta | COALESCE | role + membership |
| High-rate kinematic/presentation | DROP_OLDEST | spatial |
| Causal event | REJECT_NEW | membership + spatial + severity |
| Topology summary | COALESCE | role |
| Sensor knowledge | COALESCE | per-observer projection |

A lifecycle snapshot or causal event that cannot be delivered flags the observer for resync rather than
leaving it believing nothing happened. Serialisation consumes a per-observer projection, and the wire codec
lives in `voidcraft-contract`, which can only see `voidcraft-model` — so a codec physically cannot name a
domain truth type. 18 channels are on the wire today — `ship_alerts`, `shield_impact`, `fire_result`,
`tactical_readiness`, `tactical_picture`, `science_report`, `bridge_readout`, `ship_systems`, `weapon_fire`,
`hull_impact`, `projectile_snapshot`, `projectile_event`, `thruster_plumes`, `point_defense_fire`,
`tractor_beam`, `crew_gravity`, `decompression_state`, and `simulation_timescale`.

Persistence is versioned, checksum-verified, and refuses a future schema by name. Ship identity survives restart
(ADR-0008); components, power, atmosphere, damage, hazards, shields, sensors, and repair state each have their
own dirty-write store, and heavy graphs are written off the game thread (ADR-0089 D2). What is **not** done:
whole-flight soak and failure injection, long-running reconnect and migration campaigns, and the cross-dimension
transfer transaction. `VISION.md`'s Phase 17 boxes stay unchecked for exactly those reasons.

## Verification and CI

The baseline set, all runnable locally:

| Command | Enforces |
|---|---|
| `./gradlew build` | compilation, unit tests, and every gate below |
| `./gradlew checkFormat` | whitespace, encoding, and the 120-column code limit |
| `./gradlew checkArchitectureSources` / `checkArchitectureBytecode` | ADR-0002 boundaries over source and, authoritatively, over compiled classes |
| `./gradlew verifySelectedPins` | the resolved graph still matches the ADR-0001 pins |
| `./gradlew checkLifecycleEvidence` / `checkForceEvidence` | the committed Issue #5 and Issue #11 runtime evidence still meets its acceptance criteria |
| `./gradlew test` | unit tests, including `ClientAssetCompletenessTest`: every registered block/item has resolvable assets, and every `CombatCue` has a sound event, `sounds.json` entry, subtitle, and mono Ogg |
| `scripts/gate-failure-experiments.sh` | every gate above still fails on a seeded defect |
| `./gradlew capitalScenarioTest` | not part of `build`: the `@Tag("capital")` tests in a 4 GB JVM — the million-block USS Cosco streamed, fitted, and boarded in process |

Beyond unit tests, this repository verifies claims it cannot settle in JUnit:

- **Dedicated-server smokes** — `scripts/dedicated-server-smoke.sh` (headless boot and clean shutdown),
  `shipyard-lint-smoke.sh`, `station-binding-smoke.sh`, `helm-flight-smoke.sh`, `block-built-flight-smoke.sh`,
  `block-built-shield-smoke.sh`, `block-built-sensor-smoke.sh`, `block-built-tractor-smoke.sh`,
  `block-built-weapons-smoke.sh`, `power-block-flight-smoke.sh`, `torpedo-cascade-smoke.sh`,
  `explosion-ingress-smoke.sh`, `combat-scenarios-live.sh`, `player-usability-live.sh`. The block-built smokes
  deliberately never install a fixture and assert that they did not, so they measure the placement path rather
  than the test rig.
- **Real-client scenarios** — `scripts/combat-scenario-smoke.sh` fights a whole two-ship engagement with one
  real client and asserts sixteen beats from the server's own `inspect` output and the client log;
  `scripts/client-smoke.sh` boots a development client under Xvfb.
- **Live acceptance in CI** — internal pull requests and manual dispatch additionally run Issue #267's
  two-ship, block-built TNT shield-boundary acceptance with a real client, retaining its server, client, visual,
  and accounting evidence.
- **Client-side visual harnesses** — 88 directories under `verification/` hold capture scripts, machine-written
  state records, and mostly a `.java.txt` harness copied in for the run. They photograph or film what a test
  cannot judge: shield bubbles, beam and tractor VFX, the Tactical console across six states, the tactical plot
  and conformal overlay, the combat HUD, the viewscreen matrix, the USS Cosco tour, hangar procedures, and a
  player-usability run driven only by keys and clicks.

CI runs repository integrity, the full `./gradlew build`, and the dedicated-server smoke on a self-hosted pool
where no job holds a secret. `.github/workflows/release.yml` builds the jar on GitHub-hosted infrastructure and
publishes a **prerelease** for every merge into `main`. Full command reference:
[`CONTRIBUTING.md`](CONTRIBUTING.md).

## Roadmap: what remains

- Compose Phase 12 space into the live server (#38) — the prototype exists and is not wired.
- Give the enemy a crew that is not a developer seat (#46, #47). The scripted scenario crews are
  demonstrations, not AI, and deliberately use the production systems rather than a parallel simulation.
- Planets and orbit (#39–#41), navigation and warp (#42–#43), NPC crew and automation (#44–#45).
- Mega-scale and networking hardening (#48–#50): absolute budgets on a registered reference server (#234),
  soak and failure injection, migration, accessibility, and release readiness.
- Close the named in-game gaps: an unpowered tube launches (#239), reactor caps are developer commands (#241),
  combat repair fails closed until damage admission carries an attacker identity.
- Cluster work (ADR-0103/0104/0105, [`docs/architecture/ISSUE_GRAPH.md`](docs/architecture/ISSUE_GRAPH.md)) is
  contract work in four repositories, not mod code yet.

## Development workflow

Every implementation change begins from a GitHub issue with explicit prerequisites, non-goals, invariants,
acceptance criteria, tests, and multiplayer/performance expectations. Work is delivered as a coherent branch,
verified with the exact commands reported, and reviewed against the issue rather than a reduced reading of it.

[`AGENTS.md`](AGENTS.md) is the working agreement every human and AI contributor must read first, alongside
[`VISION.md`](VISION.md). It names the non-negotiable architecture rules, the prohibited shortcuts, and the
baseline verification commands. A milestone checkbox is checked only when the outcome is implemented, verified,
and merged. Dependencies are pinned and checksum-verified: never pass `--write-locks`,
`--refresh-dependencies`, or `--write-verification-metadata` outside the deliberate update flow in
`CONTRIBUTING.md`.

For an AI coding agent: read `AGENTS.md` and `VISION.md` before touching anything, treat
`verification/issue-2-architecture/rules/module-rules.txt` as the boundary authority, prefer evidence from code,
tests, ADRs, and merged work over prose, and do not mark work complete while a required test, doc, or acceptance
criterion is outstanding.

## Getting started

You need JDK 17 and nothing else; the committed wrapper pins Gradle 8.12 and verifies its SHA-256.

```bash
export JAVA_HOME=/path/to/jdk-17
./gradlew build                     # compile, test, and run every gate
./gradlew runServer                 # dedicated server
./gradlew runClient                 # development client
./gradlew runServer -Dvoidcraft.devCommands=true   # with the developer command suite
```

To exercise the implemented systems in game, install the published prerelease jar (or `./gradlew build` output)
alongside Minecraft 1.20.1, Fabric Loader 0.17.2+, Fabric API `0.92.6+1.20.1`, and Valkyrien Skies 2.4.11+.
Start the server with `-Dvoidcraft.devCommands=true` and use `/voidcraftdev` as a permission-level-4 operator;
the command tree does not exist without that flag.

- [`docs/dev-commands.md`](docs/dev-commands.md) — the full command reference, the fixture rig, and the manual
  walkthrough.
- [`docs/quick-combat-scenarios.md`](docs/quick-combat-scenarios.md) — one-command engagements, what they
  substitute, and what they deliberately do not do.
- [`docs/uss-cosco.md`](docs/uss-cosco.md) — the capital flagship: her decks, systems, measured flight cost.

## Repository and release status

- **Private repository.** `fabric.mod.json` declares `ARR`.
- **Release automation** publishes a `0.1.0` SemVer prerelease per merge into `main` (when the workflow's
  repository guard allows); the latest available is `v0.1.0-build.105`. These are development builds, not a
  finished game, and worlds created with one are not guaranteed to survive a later one.
- **Maturity.** Deep, heavily gated single-backend gameplay; a tested but unwired space prototype; cluster and
  platform work as Proposed contracts; no public release, and no release-readiness gate has been passed.

## Documentation map

| Document | What it is |
|---|---|
| [`VISION.md`](VISION.md) | Canonical vision, per-system status, milestones, and every decision summary |
| [`AGENTS.md`](AGENTS.md) | Working agreement for human and AI contributors |
| [`CONTRIBUTING.md`](CONTRIBUTING.md) | Exact build, run, verification, and dependency-update commands |
| [`docs/decisions/`](docs/decisions) | 110 ADRs — the authority on every boundary and status claim |
| [`docs/TECHNOLOGY.md`](docs/TECHNOLOGY.md) | Toolchain pins and VS API guidance |
| [`docs/ARCHITECTURE_PLAN.md`](docs/ARCHITECTURE_PLAN.md) | Boundaries, tick phases, threading, command surface |
| [`docs/PERFORMANCE_TARGETS.md`](docs/PERFORMANCE_TARGETS.md) | Budget rationale and the per-phase gate list |
| [`docs/NETWORKING_PLAN.md`](docs/NETWORKING_PLAN.md) | Authority rule, stream classes, per-observer budgets |
| [`docs/GITHUB_PROJECT_PLAN.md`](docs/GITHUB_PROJECT_PLAN.md) | Milestones, labels, and issue dependencies |
| [`docs/RUNNERS.md`](docs/RUNNERS.md) | Self-hosted runner isolation model and its limits |
| [`docs/architecture/ISSUE_GRAPH.md`](docs/architecture/ISSUE_GRAPH.md) | Dependency-ordered cluster and platform issue graph |

## Licensing

Voidcraft Prime is **free to play and closed source**. All rights are reserved under the root
[`LICENSE`](LICENSE) (`LicenseRef-Voidcraft-Prime`); see
[ADR-0128](docs/decisions/0128-licence-distribution-and-release-channels.md), which supersedes ADR-0004's
deferral. Players may download the jar free of charge from an official channel and run it. During closed
alpha, only invited testers may do so. Nobody may redistribute it, re-host it, sell it, or include it in a
modpack or server pack.

- **Official channels:** the Voidcraft website download, and later a CurseForge project page.
- **GitHub Releases** from `release.yml` (every push to `main`, `develop` and `qa`) are an internal channel
  for the development team. They stay internal only while this repository is private.
- **Valkyrien Skies 2** is LGPL-3.0. It is depended on, never bundled, and `LICENSE` preserves the LGPL
  rights to replace it and to debug the combination.
- **Revenue** comes from the server and website store, never from the mod. ADR-0128 D6 records the Minecraft
  EULA and Usage Guidelines limits. In particular, nothing that gives a competitive advantage may be sold.
- **Dependencies:** no dependency may change these terms without an issue that states its licence first
  (ADR-0004 D4).
