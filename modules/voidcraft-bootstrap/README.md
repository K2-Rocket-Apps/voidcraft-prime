# `voidcraft-bootstrap`

| Field | Value |
|---|---|
| Package prefix | `dev.voidcraft.bootstrap` |
| Owns | Composition root: wires every module and registers storage. |
| May depend on | every Voidcraft module |
| External policy | open, VS-forbidden, transport-forbidden |

Approved by [ADR-0002](../../docs/decisions/0002-boundaries-authority-tick-thread-model.md)
Decision D1. The machine-readable form of this row is
[`module-rules.txt`](../../verification/issue-2-architecture/rules/module-rules.txt);
both architecture gates read that file, not this table.

This module is declared, not populated. Issue #4 creates the approved structure
and its enforcement; it deliberately adds no gameplay type. Code arrives with
the issue that needs it.
