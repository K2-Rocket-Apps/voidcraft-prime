# `voidcraft-diagnostics`

| Field | Value |
|---|---|
| Package prefix | `dev.voidcraft.diagnostics` |
| Owns | Bounded metrics, inspection, and causal explanation views. |
| May depend on | voidcraft-model, voidcraft-contract, voidcraft-domain |
| External policy | allowlist |

Approved by [ADR-0002](../../docs/decisions/0002-boundaries-authority-tick-thread-model.md)
Decision D1. The machine-readable form of this row is
[`module-rules.txt`](../../verification/issue-2-architecture/rules/module-rules.txt);
both architecture gates read that file, not this table.

Issue #9 populated `dev.voidcraft.diagnostics.component` with
`ComponentInspector`: a bounded, read-only view of the registry that never
returns a type's raw extension payload. Approved by
[ADR-0009](../../docs/decisions/0009-component-registry.md).

Issue #10 extends that view with bounded physical provenance, upstream block,
last transition, dependencies, queued invalidations, ownership validity, and a
retained causal chain. `PermissionedComponentInspector` checks the server-owned
authority before allocating per-principal rate state, so an ordinary client
cannot turn diagnostics into a component-existence oracle. Approved contract
is proposed in
[ADR-0010](../../docs/decisions/0010-incremental-component-discovery-causal-topology.md).

Issue #20 adds `ShieldInspector`: a read-only view of six debug faces derived
from the same field geometry and versioned `ShipFrame` the classifier uses.

Issue #12 adds `PropulsionInspector`: the latest retained solution as bounded
phrases — requested versus achieved versus residual wrench, per-actuator
contributions capped at a limit with whole counts, and the named reason for
every excluded actuator.

Issue #13 adds `HelmInspector`: token, holder, e-stop, assist flags, and the
last residual phrase, derived from retained session state. Nothing recomputes
allocation to explain it.

Issue #15 adds `PowerInspector`: bounded per-network aggregates with the
smallest conducting-edge bottleneck, per-node isolation causes, and the update
backlog from the last P4 pump. Lines are capped, counts are exact, and the
edge sweep reads the retained edge list under a cap — it never walks
connectivity. This is a server-side developer surface, not a client
projection. Issue #16 appends allocated generation, consumption, charge,
discharge, and unused on those same bounded network lines.

Issue #23 adds `DamageInspector`: last committed energy, mutation units,
partition, truncation, secondary proposals, per-ship and server-wide admission
metrics, and the split observation, as at most eight phrases. It never lists
affected cells.

Issue #36 adds `dev.voidcraft.diagnostics.lock`: `PermissionedLockInspector`,
the only reader that answers which ship each seat aboard a hull is locked onto.
It follows `PermissionedKnowledgeInspector` — permission checked before any rate
state is allocated and before any lookup, rate limited per operator, a bounded
principal map, and a bounded drop-oldest audit ring — because it is the second
view in the stack that bypasses a projection rather than going through one. The
lock list is capped and both the cap and the true count are reported, so an
operator can tell a complete answer from a partial one; unlike `visualize`, the
size of the answer is not something the caller chose, so a refusal would be
unactionable. Interference is the exact permille here and an
`InterferenceBand` everywhere else.
