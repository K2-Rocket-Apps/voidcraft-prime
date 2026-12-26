# `voidcraft-adapter-vs`

| Field | Value |
|---|---|
| Package prefix | `dev.voidcraft.adapter.vs` |
| Owns | Server-side Valkyrien Skies adapter. |
| May depend on | voidcraft-model, voidcraft-contract, voidcraft-domain |
| External policy | open, VS-restricted |

Approved by [ADR-0002](../../docs/decisions/0002-boundaries-authority-tick-thread-model.md)
Decision D1. The machine-readable form of this row is
[`module-rules.txt`](../../verification/issue-2-architecture/rules/module-rules.txt);
both architecture gates read that file, not this table.

**Engine note (2026-12-22).** Valkyrien Skies 2.4.11 is today's engine and players
still need it. The owner has approved replacing it with Voidcraft's own ship engine.
This module stays until Phase 8 of that work takes Valkyrien Skies out of the build.

Issue #4 created the structure and its enforcement. Issue #7 populated it with
the live Valkyrien Skies implementation of the Ship API, approved by
[ADR-0007](../../docs/decisions/0007-ship-api-adapters-bridge-and-conformance.md):

| Type | What it is |
|---|---|
| `VsShipAdapter` | every Ship API port over a running server, plus phase P0 reconciliation |
| `VsShipRecord` | Voidcraft's own record of one engine ship — key, epoch, state, bridge |
| `VsConversions` | the one place an engine value becomes a Voidcraft value, and refuses |
| `VsShipApiBackend` | the adapter, presented to the shared contract suite |

Issue #10 gates `DISCOVERED -> ACTIVE` on the incremental component index
publishing, admits block reads during that declared index-build state, and
coalesces every successful server `setBlock` mutation into the Ship API
structure-event path. Voidcraft-authored plans preserve their explicit plan
provenance; their generic callbacks may coalesce redundantly so secondary
neighbor-authored mutations can never be hidden.

Everything the engine offers stops here. Nothing below this module names a
Valkyrien Skies type, and both boundary gates enforce that rather than trusting
it — including two seeded-defect experiments added by Issue #7.

**Status.** Proved by execution. This module runs inside a dedicated server with
Valkyrien Skies 2.4.11 on Minecraft 1.20.1 and passes the same 45-check contract
suite the fake is held to — 42 passed, 0 failed, 3 skipped, against a real
assembled ship with two clients connected. The harness is
[`verification/issue-7-ship-adapters`](../../verification/issue-7-ship-adapters/README.md)
and its evidence is re-judged on every build by
`./gradlew checkAdapterConformanceEvidence`.

The first live run failed two checks, both real defects in this module. ADR-0007
records them, and they are the reason the harness exists rather than a footnote
to it.

Issue #12 makes the physics view carry the inertia tensor: `kinematicsOf`
reads `BodyInertia.getInertiaTensor` on the game thread and the physics-thread
result frames read `PhysShip.getMomentOfInertia`, both on the Issue #1
approved surface, converted by `VsConversions.inertiaOf` with the same
refuse-rather-than-throw boundary as every other conversion.

Issue #30 adds the engine-neutral decompression entity port. Its implementation converts one
ship-local aperture radius to a world AABB, uses an abortable indexed query capped at one overflow
visit, raycasts obstruction, classifies bounded effective mass, and applies the final server
velocity. No Minecraft entity type crosses into gameplay code. See
[ADR-0035](../../docs/decisions/0035-decompression-effects-and-powered-automatic-bulkheads.md).

Issue #338 (ADR-0082 Amendment 2) keeps a capital hull's disabled Valkyrien Skies drag controller from growing a
queue for the life of the ship. `VsCapitalDragState` is the per-ship policy: the aerodynamics off at the capital
size (again if the engine gives the ship a new controller), then a drain each tick, held back until the physics
callback has fired four times since the disable so that it is never a second consumer of the engine's own loop.
`VsDisabledDragQueue` finds the controller's block-change queue by shape on the live object and removes up to 32,768
events or 2 ms of them a pass. It names no implementation class, but it does read an implementation object's private
field, which ADR-0082 D6 records as a narrow exception to ADR-0001's prohibition. `module-rules.txt` carries one
`permit-test` line for the controller's class, for `VsCapitalDragRealControllerTest` (the real pinned controller,
which is what holds the shape). It applies only under this module's own `src/test/` tree (Issue #390): a production
class that names the controller fails both architecture gates.
