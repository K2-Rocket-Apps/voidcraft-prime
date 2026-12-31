# `voidcraft-client`

| Field | Value |
|---|---|
| Package prefix | `dev.voidcraft.client` |
| Owns | Presentation: HUD, consoles, viewscreen, particles, audio, interpolation. |
| May depend on | voidcraft-model, voidcraft-contract |
| External policy | open, VS-forbidden, server-type-forbidden |

Approved by [ADR-0002](../../docs/decisions/0002-boundaries-authority-tick-thread-model.md)
Decision D1. The machine-readable form of this row is
[`module-rules.txt`](../../verification/issue-2-architecture/rules/module-rules.txt);
both architecture gates read that file, not this table.

Issue #4 created the approved structure and its enforcement, with no gameplay
type. Later issues added the code. The notes below cover some of them, not all.

Issue #19 adds `dev.voidcraft.client.bridge.AccessibilityConfig`: engine-agnostic
motion/flash/shake/volume/color-safe-palette/text-alternative settings, loaded
and persisted as JSON by `voidcraft-adapter-fabric-client`'s
`AccessibilityHolder` (the module that owns where the file lives). The console
screens in `voidcraft-adapter-fabric-client` read it before running the one
presentation effect this issue adds that it gates — a pulsing critical-alert
border, replaced by a steady color when flash is reduced. See
[ADR-0019](../../docs/decisions/0019-bridge-stations-alerts-and-external-view.md).

The geometry of ship-anchored effects lives here too, as pure functions of a ship's render transform, tested with no
client running: `shield/ShieldBubbleGeometry` (ADR-0063 D10), `weapon/WeaponTracerGeometry`,
`tractor/TractorBeamGeometry`, `pointdefense/PointDefenseGeometry`, and `propulsion/ThrusterPlumeGeometry`,
`ThrusterWakeGeometry` and `ThrusterTrailHistory`. It names JOML and no ship engine. The draw calls that consume it
are in `voidcraft-adapter-fabric-client`.
