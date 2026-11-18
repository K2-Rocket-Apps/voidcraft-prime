# Client graphics settings

The Voidcraft menu's Graphics page stores one client-local profile in `config/voidcraft-graphics.json`. The file is
independent of the world and server and has no network or gameplay meaning. Schema version 1 defaults to Medium when a
file is absent, malformed, invalid, or from another schema. A newer-version file is not overwritten. A change publishes
an immutable snapshot immediately; a coalescing worker writes it in order through a temporary file. The page reports a
failed or pending save. At shutdown the client waits up to five seconds for the worker and logs a warning on failure.

| Preset | Viewscreen cap | Work target | Coverage | Holograms | Impact / trail / shield / hull budgets |
| --- | --- | --- | --- | --- | --- |
| Low PC | 512 × 288 | 5% | 50% | 600 px/m | 8 / 128 / 6 / 12 |
| Low | 768 × 432 | 7% | 75% | 900 px/m | 16 / 256 / 12 / 24 |
| Medium | 1280 × 720 | 10% | 100% | 1200 px/m | 24 / 512 / 24 / 36 |
| High | 1920 × 1080 | 10% | 100% | 1200 px/m | 24 / 512 / 24 / 36 |
| Ultra | 2560 × 1440 | 10% | 100% | 1200 px/m | 24 / 512 / 24 / 36 |
| Cinematic | 3840 × 2160 | 10% | 100% | 1200 px/m | 24 / 512 / 24 / 36 |

The numeric budgets are respectively detailed projectile impact spark sequences, torpedo trail points, shield flare
sources, and hull sparks per client tick. Lower values retain the core explosion, projectile launch flashes, and shield
shells. These are bounded settings, not measured performance guarantees. Low PC and Low turn off decorative space dust
and directional sunlight; Medium and higher leave both on. Custom lets a player change each supported control without
changing the last named preset. Startup feature disables always win; Iris shader packs also suppress directional
sunlight. Existing accessibility preferences remain independent and continue to govern matching effects.

Viewscreen caps are maximums, not fixed allocations: panel size and adaptive coverage select the actual picture, and
the GPU texture-size limit can reduce the cap. The scheduler's work share is a target, not a guarantee: it retains the
existing two-refreshes-per-second floor even if an expensive pass exceeds that target. Seat hologram density scales
texture dimensions while retaining the painter's logical layout. A changed target is rebuilt on the render thread when
needed; the old completed texture is retained until the replacement is valid, and failures are logged. These controls
never change Minecraft video settings, server simulation, event admission, or network packets.

Renderers read cached effective settings from `GraphicsSettingsHolder.effective()` or immutable per-system budgets
from `GraphicsSettingsHolder.get().profile().targets()`. New integrations must preserve capability, debug and
accessibility restrictions and avoid disk I/O or GPU resource operations in a menu callback. The target caps are based
on current bounded engines; a later renderer may refine their measured quality/performance behavior without inventing
an independent preset table.

Example:

```json
{
  "schemaVersion": 1,
  "selected": "custom",
  "lastNamed": "high",
  "profile": {
    "viewscreenWidth": 1920,
    "viewscreenHeight": 1080,
    "motes": false,
    "sunlight": true,
    "workSharePercent": 7,
    "targets": {
      "coveragePercent": 100,
      "hologramPixelsPerMetre": 1200,
      "impactSequences": 24,
      "trailPoints": 512,
      "shieldEffects": 24,
      "hullSparksPerTick": 36
    }
  }
}
```
