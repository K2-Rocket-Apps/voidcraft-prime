# `voidcraft-domain`

| Field | Value |
|---|---|
| Package prefix | `dev.voidcraft.domain` |
| Owns | Simulation systems, derived graphs, and the Voidcraft ports. |
| May depend on | voidcraft-model |
| External policy | allowlist |

Approved by [ADR-0002](../../docs/decisions/0002-boundaries-authority-tick-thread-model.md)
Decision D1. The machine-readable form of this row is
[`module-rules.txt`](../../verification/issue-2-architecture/rules/module-rules.txt);
both architecture gates read that file, not this table.

Issue #4 created the structure and its enforcement. Issue #6 populated
`dev.voidcraft.domain.ship` with the Voidcraft Ship API, approved by
[ADR-0006](../../docs/decisions/0006-ship-api-coordinate-lifecycle-and-error-model.md):

| Port | Answers |
|---|---|
| `ShipDirectory` | which incarnation a persisted identity resolves to, and what state it is in |
| `ShipLifecyclePort` | when a ship moves through the lifecycle state machine |
| `ShipStatePort` | where a ship is, and how it is moving |
| `ShipLocatorPort` | which ship, if any, a world position belongs to |
| `ShipBlockPort` | what a ship's cells contain, and the one way they may change |
| `ShipPhysicsPort` | the two ends of the game-thread/physics-thread bridge |
| `ShipProximityPort` | whether an actor is near enough to a station to operate it |

Every port declares the threads it may be called from with `@CalledOn`, and every
phase-scoped operation declares its tick phases with `@CalledIn`.
`ShipApiSurfaceTest` asserts both, plus that no engine type and no client-only
coordinate space reaches a signature.

No simulation system lives here yet. Code still arrives with the issue that
needs it.
