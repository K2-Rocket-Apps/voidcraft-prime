# Issue #156 — point-defense presentation on a real client

The real Fabric development client rendered these captures against a real Valkyrien Skies fixture.

| File | Evidence |
|---|---|
| `03-salvo-1.png`, `04-salvo-2.png`, `05-salvo-3.png` | Fixed-camera progression of compact green point-defense dashes; 04 also shows the white-green interception flash. |
| `02-intercept-kill-flash.png` | Committed `INTERCEPT` flash, distinct from a hull-impact effect. |
| `06-tactical-mode-readout.png` | Tactical's `Point-defense — mixed (8 mounts; 5 auto, 2 manual, 1 off)` readout. |
| `shots.txt` | Real fixture resolution, accepted 3/3 or 4/4 volleys, stored intercepts, and all captures. |

The beam comparison is deliberately linked rather than fabricated into a blank combined frame:
[`Issue #149's continuous turret beam`](../issue-149-beam-vfx/01-turret-hit-near.png) contrasts with
the several short travelling dashes here. `PointDefenseTracerStyleTest` and
`PointDefenseRendererTest` pin that distinction.

## Method and limit

The harness creates a superflat world, runs `/voidcraftdev ship spawnfixture 8 -60 8`, resolves the
real VS ship and its render transform. No live developer command makes a mount engage a round, so it
feeds packet-shaped committed volleys into `PointDefenseClientState.acceptVolley` and a committed
`INTERCEPT` into `ProjectileClientState.acceptEvent`: the exact post-decode receiver paths. It does
not simulate targeting, damage, or a success outcome.

Captured on Windows 11: Fabric Loom `runClient`, Minecraft 1.20.1, Java 17, 1280x720, no resource
pack or shader. Screenshots prove presentation, not frame rate or multiplayer-load performance.

## Reproduce

1. Copy `PointDefensePreview.java.txt` beside the point-defense client source as `PointDefensePreview.java`.
2. Add `PointDefensePreview.register();` after `PointDefenseRenderer.registerAll();` in `VoidcraftClientBootstrap`.
3. Run `capture.sh` under Java 17.
4. Revert steps 1 and 2; the harness must never ship in mod sources.
