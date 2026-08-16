# `voidcraft-application`

| Field | Value |
|---|---|
| Package prefix | `dev.voidcraft.application` |
| Owns | Tick phase driver, command validation, budgets, causal journal, command ingress. |
| May depend on | voidcraft-model, voidcraft-contract, voidcraft-domain |
| External policy | allowlist |

Approved by [ADR-0002](../../docs/decisions/0002-boundaries-authority-tick-thread-model.md)
Decision D1. The machine-readable form of this row is
[`module-rules.txt`](../../verification/issue-2-architecture/rules/module-rules.txt);
both architecture gates read that file, not this table.

Issue #10 adds `ComponentTickDriver`, the runtime-independent P2/P8 budget
driver for incremental component discovery and ownership reconciliation. Fabric
only supplies the tick at the composition boundary; this driver names no
Minecraft or Valkyrien Skies type.

Issue #20's P8 shield-hit commit lives on `ShieldSystem`. Frame bind after P1
uses `ShipStatePort.frameOf` from the composition root.

Issue #13 adds `FlightTickDriver`, the runtime-independent P1/P6/P8/P10 driver
for physics-result ingest, Helm demand, and propulsion solve. It names no
Minecraft or Valkyrien Skies type. Bind prefers the P1-accepted kinematics
view over a live adapter re-query. A lifecycle fence clears the ingest
watermark.

Issue #15 adds `PowerTickDriver`, the P4 pump over ADR-0012's topology
scheduler. Issue #16 adds the optional P5 solve on the same driver: it reads
the published view, degrades on a dirty or ownership-invalid view, and never
walks the live graph.

Issue #19 composes `StationTickDriver` (Issue #18) into the live tick loop for
the first time and adds `dev.voidcraft.application.station.StationGateway`:
the narrow model/contract-typed facade `voidcraft-adapter-fabric` calls for
ship/cell resolution, station binding, sessions, leases, and command
submission. It exists because ADR-0002 Decision D1 lets a Fabric transport
module depend on this module and nothing that can name a domain mutator
directly; the gateway is that boundary made concrete for physical stations.
See [ADR-0019](../../docs/decisions/0019-bridge-stations-alerts-and-external-view.md).
