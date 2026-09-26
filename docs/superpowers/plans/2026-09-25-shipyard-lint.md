# Shipyard Lint Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task by task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Implement issue #138 as a read-only, bounded `/voidcraftdev lint <ship>` inspection with human and machine-readable findings.

**Architecture:** The Fabric command calls a narrow application gateway. A bootstrap-only lint service reads retained published topology, allocation, component, shield, station, and atmosphere views on the game thread and emits immutable findings. It never calls command, mutation, or event surfaces. A check that cannot be supported by a published view reports `WARN` and names the unavailable evidence; a genuinely broken applicable subsystem reports `FAIL` with ship-local cells.

**Tech Stack:** Java 17, Gradle 8.12, Fabric 1.20.1, JUnit 5, the repository's locked VS 2.4.11 dependency graph.

**Spec:** [Issue #138](https://github.com/CrazyMan28/voidcraft-prime/issues/138), ADR-0002, ADR-0003, and `docs/dev-commands.md`.

## Global Constraints

- One approved issue: #138. No new simulation state or unrelated dependency changes.
- The command remains behind `-Dvoidcraft.devCommands=true` and permission level 4.
- Lint must not mutate components, topology, the causal journal, or ship blocks.
- Use existing published views and the existing `ControlAllocator` for hypothetical maneuver solves.
- Cap per invocation work and report elapsed wall time and input counts.
- Report all limitations and baseline gate failures truthfully; do not update pin metadata on Windows.

## Review Focus

- A stale or dirty published topology must not be reported as a clean PASS.
- A fixture lacking an interior must not be called a broken atmosphere.
- A single-reactor `ship-patrol` must not be reported as capable of reactor distribution.
- A command caller below permission level 4 must not see a lint result.
- An overlarge ship must not cause an unbounded block scan on the server tick.

---

### Task 1: Report contract and command boundary

**Files:** `modules/voidcraft-application/.../devcommand/ShipLintReport.java`, `ShipLintFinding.java`, `DevCommandGateway.java`; `modules/voidcraft-adapter-fabric/.../devcommand/DevCommands.java`; tests in the matching modules.

- [ ] Write schema, escaping, ordering, optional fixture-class, and command-gating tests.
- [ ] Run targeted tests and record expected red failures.
- [ ] Implement minimal immutable report, deterministic JSON, and command output.
- [ ] Run targeted tests to green and commit.

### Task 2: Published-view power and propulsion checks

**Files:** `modules/voidcraft-bootstrap/.../devcommand/ShipLint.java`, `DevCommandContext.java`, `VoidcraftBootstrap.java`; targeted bootstrap tests.

- [ ] Write broken power topology, generation, storage, six-direction, three-rotation, redundancy, and adjacency tests.
- [ ] Verify red failures.
- [ ] Read published power views and ask `ControlAllocator` for bounded hypothetical maneuvers; report exact component cells.
- [ ] Verify green and commit.

### Task 3: Atmosphere, shields, survivability, and access

**Files:** lint service and the fake ship fixture harness; targeted bootstrap tests.

- [ ] Write broken seal, life support, airlock, compartment connectivity, bare shield face, emitter imbalance/adjacency, critical co-location/exposure, and unreachable-console tests.
- [ ] Verify red failures.
- [ ] Read the published compartment graph, component registry, shield bank, and station registry; perform bounded graph traversal only.
- [ ] Verify green and commit.

### Task 4: ADR-0003 conformance and cost bounds

**Files:** lint service, exact class table parser or verified constants, targeted tests and benchmark evidence.

- [ ] Write tests for all named counts, off-by-one mismatches, unknown classes, deterministic order, and over-budget refusal/defer behavior.
- [ ] Verify red failures.
- [ ] Add bounded class comparisons and a safe path for counts absent from retained views.
- [ ] Verify green and commit.

### Task 5: Integration, evidence, documentation, review, and merge

**Files:** `docs/dev-commands.md`, `AGENTS.md`, `verification/issue-138-shipyard-lint/` evidence, issue/PR metadata.

- [ ] Test a clean fixture and every deliberately broken fixture; assert registry records/dirty state, topology versions, and journal remain unchanged.
- [ ] Run targeted tests, `test`, `checkFormat`, architecture gates, pin gate, and `build`; run dedicated-server and client smoke on the supported Linux runner.
- [ ] Capture clean and broken command output and timing.
- [ ] Obtain independent subagent review before push; fix each real finding and re-run its reproducer.
- [ ] Run pre-merge security review, push branch, open a PR into `main`, attach it, wait for every CI check to pass, merge, and close #138 only if all criteria are actually met.
