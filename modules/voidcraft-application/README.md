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
