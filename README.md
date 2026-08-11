# VOIDCRAFT PRIME

Voidcraft Prime is a planned mega-scale multiplayer starship simulator built inside Minecraft. Its ships are not menus or health bars: they are moving, multi-deck block structures whose propulsion, power, atmosphere, shields, weapons, sensors, damage, and crew workflows affect one another.

> **Current status — planning/bootstrap only.** No mod, gameplay system, block, item, UI, or renderer has been implemented. The repository currently contains the architecture and issue roadmap that implementation agents must follow.

## What makes it different?

A hit is intended to be a chain of physical and operational consequences: directional shields absorb part of the energy, armor and hull blocks may fail, a breach changes compartment pressure, destroyed conduits disconnect downstream systems, lost thrusters alter the available force and torque, and the bridge reports those real failures to the crew.

The project is built around six principles:

- block-built ships remain physical places that players walk through;
- ship-local position and orientation matter to flight, targeting, shields, and damage;
- simulation systems connect through explicit contracts and traceable events;
- the server owns authoritative gameplay state;
- large ships are simulated from changed and active state, never by blindly scanning every block every tick;
- visual and audio feedback reports real simulation state rather than inventing disconnected spectacle.

## Why Valkyrien Skies?

[Valkyrien Skies 2](https://github.com/ValkyrienSkies/Valkyrien-Skies-2) already provides the moving-ship and physics foundation that Voidcraft Prime needs. The initial research baseline is Minecraft 1.20.1, Fabric, Java 17, and the stable VS 2.4.11 release. Exact dependency resolution remains the first implementation prerequisite.

Voidcraft gameplay will not call VS APIs throughout the codebase. Weapons, shields, atmosphere, power, sensors, and crew systems will depend on a Voidcraft-owned Ship API; a replaceable adapter will translate those operations to VS. VS owns moving structures, transforms, collision, mass, and rigid-body integration. Voidcraft owns starship gameplay and simulation.

See [Technology Baseline](docs/TECHNOLOGY.md) and [Architecture Plan](docs/ARCHITECTURE_PLAN.md) for the current evidence and boundaries.

## Roadmap

Development starts with research and integration gates, then advances through the ship abstraction, flight, components, power, bridge operations, shields, damage, atmosphere, sensors, space, planets, warp, and AI. Mega-scale profiling and multiplayer verification are continuous gates, with a final dedicated hardening phase.

- [Canonical vision and progress tracker](VISION.md)
- [Architecture decision records](docs/decisions)
- [GitHub milestone and issue index](docs/GITHUB_PROJECT_PLAN.md)
- [Performance targets](docs/PERFORMANCE_TARGETS.md)
- [Networking plan](docs/NETWORKING_PLAN.md)
- [Self-hosted runner operations](docs/RUNNERS.md)
- [Agent working agreement](AGENTS.md)

## How development works

Every implementation change begins from a GitHub issue with explicit prerequisites, non-goals, invariants, acceptance criteria, tests, and multiplayer/performance expectations. Work should be delivered as a coherent branch or worktree, verified with the exact commands reported in the pull request, and reviewed against the issue rather than against a reduced interpretation of it.

Future agents must read [AGENTS.md](AGENTS.md) and [VISION.md](VISION.md) before changing the repository. A milestone checkbox is checked only after the corresponding work is actually merged and verified.

## Project phase

Voidcraft Prime is in **Phase 0 - Research & architecture**. Two decisions are accepted: [ADR-0001](docs/decisions/0001-toolchain-vs-physics-baseline.md) pins the toolchain, dependency graph, VS public API surface, and native constraints, and [ADR-0002](docs/decisions/0002-boundaries-authority-tick-thread-model.md) fixes the module boundaries, server tick phases, thread ownership, ship lifecycle, command surface, and causal journal. ADR-0002 was accepted at revision 7 after nine independent reviews rejected six earlier revisions; its executable verification lives in [`verification/issue-2-architecture`](verification/issue-2-architecture/README.md). The next recommended task is [Issue #3: Define scale tiers, budgets, fixtures, replication contract, and profiling policy](https://github.com/CrazyMan28/voidcraft-prime/issues/3).

License selection is intentionally deferred; this private repository currently grants no public distribution license.
