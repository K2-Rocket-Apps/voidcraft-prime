# `voidcraft-adapter-fake`

| Field | Value |
|---|---|
| Package prefix | `dev.voidcraft.adapter.fake` |
| Owns | Deterministic port implementations for fixtures. |
| May depend on | voidcraft-model, voidcraft-contract, voidcraft-domain |
| External policy | allowlist |

Approved by [ADR-0002](../../docs/decisions/0002-boundaries-authority-tick-thread-model.md)
Decision D1. The machine-readable form of this row is
[`module-rules.txt`](../../verification/issue-2-architecture/rules/module-rules.txt);
both architecture gates read that file, not this table.

Issue #4 created the structure and its enforcement. Issue #7 populated it with
the deterministic Ship API implementation ADR-0006 deferred, approved by
[ADR-0007](../../docs/decisions/0007-ship-api-adapters-bridge-and-conformance.md):

| Type | What it is |
|---|---|
| `FakeShipWorld` | every Ship API port over a deterministic in-memory world |
| `FakeShip` | one ship's game-thread-owned state |
| `FakeShipApiBackend` | that world, presented to the shared contract suite |

Three properties are deliberate rather than incidental, and ADR-0007 D3 explains
each: the world holds **many ships**, it drives the **real**
`ShipPhysicsBridge` rather than a queue a test can reach into, and its chunk
claim is **larger than its blocks** — which is the only reason ADR-0006 D6's
claim-is-not-occupancy rule is observable at all.

**It is never more permissive than the live contract.** Every refusal the
Valkyrien Skies adapter can produce is reachable here, which is why `suspend`,
`markRegionNotResident`, and `withholdPhysicsView` exist. A subsystem that passes
against this fake is meant to pass against the engine, and a fake that only ever
succeeded would make that promise false.

Issue #9 added `FakeShipWorld.reposition` so a component's ship-local placement
can be proved stable across a transform change without rewriting the record.
Approved by [ADR-0009](../../docs/decisions/0009-component-registry.md).

Issue #20 uses `frameOf` and `reposition` to classify impacts against a moving
ship, a stale frame version, and an unloaded ship without touching VS types.

Issue #12 adds a settable inertia tensor, `setMass`, and opt-in deterministic
wrench integration (`integratePublishedWrenches`): one `1/60` s explicit-Euler
step of the held actuator frame per simulated physics tick, so allocator
output becomes observed velocity without an engine. Off by default; the echo
path now reflects a held frame's version and generation, as the live adapter
does.

Issue #13 drives that integration from validated Helm intent: stick → assists
→ the same allocator → published wrench → observed velocity, plus scripted
asymmetric damage and power starvation. The fake-adapter suite does not import
`FlightTickDriver` or `HelmProjector`; it drives bind/solve/commit/publish by
hand so the module stays inside its approved edges.

Issue #15 places power blocks through committed mutation plans: discovery
authors the components under a bounded cell budget, `PowerNetworkSystem` turns
the events into networks, a breaker command gates exactly its physical links,
and unload/reload rebuilds the same partition with stable component keys. The
suite drives the P4 pump by hand for the same module-edge reason.

Issue #16 drives P5 on that published view: a generator and conduit power a
face-adjacent thruster and starve a gapped one, writing actuator power
fractions without importing `PowerTickDriver` or `PowerProjector`.
