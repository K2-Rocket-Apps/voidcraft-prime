# `voidcraft-engine`

| Field | Value |
|---|---|
| Package prefix | `dev.voidcraft.engine` |
| Owns | Voidcraft's own ship engine: bodies made of blocks, how they move, and how they push, break and slow each other. |
| May depend on | voidcraft-model |
| External policy | allowlist |

Approved by [ADR-0183](../../docs/decisions/0183-voidcraft-owns-its-ship-engine.md) Decision D2. The machine-readable form
of this row is [`module-rules.txt`](../../verification/issue-2-architecture/rules/module-rules.txt); both architecture
gates read that file, not this table. [The engine rules](../../docs/ship-engine-rules.md) say how the engine has to behave.

**The game does not use this module yet.** Only tests do. It is not bundled into the mod jar, and production code of the
bootstrap module that names it fails both architecture gates with `OWN_ENGINE_NOT_IN_USE`.

## What works

Bodies move and turn under forces, gravity, and air and water with a drag table. Their weight, centre and inertia follow
the blocks that are left and what they carry. Hulls push each other and the ground, crush, tear and grind, and slow down
by exactly what that costs: [how a contact works](../../docs/ship-engine-contact.md). A piece that breaks off flies on as
a body of its own. Every block has a row in `MaterialTable`, in the versions `today`, `A`, `B` and `C`.

**Not there yet**, and coming in the next steps of issue #1049: no body rests or coasts, soil is not packed, fluids do
nothing, shields and landing feet do not push, and all groups are solved one after the other.

## Packages

| Package | What it holds |
|---|---|
| `engine` | `EngineRegion`, its config, what goes into a step and what comes out |
| `engine.body` | A body, its cells, weight and motion, and the frozen view other threads read |
| `engine.material` | `MaterialTable`: strength, work, grip and weight of each block, with a name and a version |
| `engine.rule` | Who may break in a contact, and the one answer a contact has |
| `engine.ground` | The ground as the engine sees it: breakable, rigid, unknown or empty |
| `engine.force` | Force frames of ships, gravity, and the shape for air and water |
| `engine.contact` | Contact groups, patches, the ledger of energy and momentum, shields and landing feet |
| `engine.solver` | How one step of the bodies that touch is worked out. Nothing outside the module sees it |
| `engine.event` | The ordered list of changes |
| `engine.memory` | What the solver remembers between steps, written out by contact group |
| `engine.record` | A recording of a crash: start, table, poses, block changes and events |

Many of these types are shapes that nothing fills yet. Each says so.

`src/lab` is [the crash lab](../../docs/crash-lab.md): test code that puts ships in a region and judges what happens. This
module's tests and those of the root project, which has the ship builders, both compile it.
