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
[ADR-0009](../../docs/decisions/0009-component-registry.md). Causal explanation
of *why* a component failed remains Issue #10's journal work.
