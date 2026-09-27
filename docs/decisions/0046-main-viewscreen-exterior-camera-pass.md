# ADR-0046: Main viewscreen exterior-camera pass

- **Status:** **Proposed** — Issue #215's physical hull camera and multi-block main viewscreen.
- **Amended:** [ADR-0064](0064-viewscreen-secondary-pass-isolation.md) isolates the exterior pass from
  the player's own frame; [ADR-0065](0065-bridge-tactical-picture-on-the-main-viewscreen.md) draws the
  Tactical seat's picture into the image, pushed by the server to players who can read the screen — the
  screen itself still requests nothing.
- **Decision date:** 2026-09-22
- **Owner:** [Issue #215](https://github.com/CrazyMan28/voidcraft-prime/issues/215)
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0016](0016-power-generation-storage-allocation.md),
  [ADR-0019](0019-bridge-stations-alerts-and-external-view.md), and
  [ADR-0026](0026-placed-block-ship-ownership.md)

## Context

ADR-0019 D7 deliberately shipped an instrument rather than pretending that it had an exterior
camera. Issue #215 is the follow-up that authorizes the real rendering work. It must remain a
presentation of state and world data the client already has: a panel is not a sensor, and a
screen cannot request chunks, entities, target information, or an alternate server view.

This decision supersedes only ADR-0019 D7's no-exterior-rendering restriction. Its bridge
instrument remains valid, and the new camera pass is deliberately a separate physical block path
rather than a silent reinterpretation of that UI.

## Decision D1 — The hull camera is authoritative physical hardware

`voidcraft:hull_camera` is discovered as one ordinary component with health and an attached four
watt continuous power load. A viewscreen block resolves its own `ShipBlockSite` through the
placed-block gateway and asks the server's `BridgeStatusSource` for a camera on precisely that
ship. A numeric key belonging to another ship is refused, never treated as globally observable.
The persisted key is the validated link; a first unlinked panel selects a deterministic same-ship
camera only. Removing, destroying, or making the selected component inoperative produces `NO
SIGNAL`; a not-served load produces `UNPOWERED`; health below 50% while served produces
`DEGRADED`; otherwise the state is `LIVE`.

The camera block's server-synchronized horizontal `FACING` is its ship-local optical vector.
Its block cell is transformed as a position and its facing as a direction at the one named client
boundary. The two are intentionally not interchangeable: translation applies to the eye, never
to the forward vector.

## Decision D2 — A panel is a bounded solid rectangle

Adjacent viewscreen tiles with the same face and selected camera form one panel only when their
connected cells are a hole-free rectangle in a single plane. The maximum is 8 tiles wide by 5
tiles high; a wider, taller, holed, mixed-facing, or over-40-cell connected shape has no target
and draws its status treatment. The client only inspects already-present neighboring block
entities and stops after the first 41 cells, so validation neither force-loads chunks nor scales
with a ship.

Every tile maps its own exact `u/v` section of the common camera target. Disconnected panels may
show the same camera but do not expand each other's rectangle.

## Decision D3 — Two pooled targets are the whole rendering budget

The client owns exactly two reusable `TextureTarget`s, each 512×288 RGBA with depth. At most the
nearest two visible, `LIVE` or `DEGRADED` panels within 48 metres of the player retain a target.
Targets update every frame through 16 metres, and every third frame from greater than 16 through
48 metres. A culled, unlinked, unpowered, no-signal, out-of-range, broken, or no-longer-visible
panel releases its lease. Targets are destroyed when the client world changes or disconnects.

The secondary pass uses Minecraft's already-loaded `ClientLevel` and cannot alter networking or
chunk/entity tracking. It reuses the main level renderer with a separate camera, guarded so a
screen inside the alternate view neither draws itself nor schedules another pass. The pass captures
and restores the main render target, viewport, projection, and model-view/normal matrices in a
`try/finally`, including when the nested renderer throws.

## Decision D4 — Failure and accessibility remain readable

The physical panel and full-screen interaction view draw a state treatment for every authoritative
signal. The full-screen overlay always names the state and camera coordinates instead of relying
on colour. In ordinary motion `DEGRADED` retains the exterior image with steady amber scanlines.
When `motionReduced` is enabled, degraded feeds become a deterministic static/noise field with
text; no stale moving image or flicker survives the setting. `NO SIGNAL` and `UNPOWERED` use the
same static/text path.

## Consequences and limits

- This is an exterior world view, not sensor/tactical data. Target, planet, ship classification,
  zoom controls, recording, and free camera movement are explicitly out of scope.
- Shader-mod compatibility remains a manual compatibility concern. The pass restores vanilla
  state, but it cannot promise third-party framebuffer ownership conventions.
- The 512×288 target is about 0.56 MiB for colour plus 0.56 MiB for a 32-bit depth attachment;
  two active targets are therefore about 2.25 MiB before driver overhead.
- Visual evidence is collected by the client harness described in
  [`docs/viewscreen.md`](../viewscreen.md). It demonstrates pixels and the documented state
  treatments on its stated host; it does not prove every GPU, shader mod, or network implementation.

## Verification

- `ViewscreenStateResolverTest`, `ViewscreenCameraResolverTest`,
  `ViewscreenPersistedStateTest`, and
  `PowerAllocationSystemTest.hullCameraDrawsContinuousAttachedPower` pin authority, same-ship
  linking, durable failed links, destruction, threshold, and power behavior.
- `ViewscreenLifecycleIntegrationTest` drives the fake Ship API's actual block discovery, power
  topology, damage update, reload revalidation, and physical block removal. It proves the camera
  component's lifecycle; the temporary client harness remains the evidence for the rendered block
  entity and full-screen menu.
- `ViewscreenPanelTest`, `ViewscreenPoseTest`, `ViewscreenRenderPlanTest`, and
  `ViewscreenPresentationTest` pin rectangle rejection, position/direction transform discipline,
  the two-target/16/48/third-frame schedule, and reduced-motion status behavior.
- `checkArchitectureSources`, `checkArchitectureBytecode`, and `verifyClientOnlyPackaging` keep
  Valkyrien Skies types within `voidcraft-adapter-vs-client` and client code out of the dedicated
  server package.
