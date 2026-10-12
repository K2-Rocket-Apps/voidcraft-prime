# ADR-0117: Public bridge readouts on physical monitors

- **Status:** Proposed, pending Issue #427 live client evidence and owner review
- **Decision date:** 2026-10-11
- **Owner:** [Issue #427](https://github.com/CrazyMan28/voidcraft-prime/issues/427)
- **Prerequisite:** [ADR-0019](0019-bridge-stations-alerts-and-external-view.md)

## Context

Issue #427 authored the bridge's physical kit. The owner first extended its scope on 2026-10-11
for Engineering, then explicitly approved the same physical monitor treatment for all seven
station blocks. Each monitor shows a distinct passive role readout and a small projection of its
own ship's client-visible blocks. Existing menus continue to own controls. Touch input belongs
to #434; a free-standing world-space hologram belongs to #435.

## Decision

Each role publishes exactly 13 integers through an explicit public whitelist. Engineering keeps
its original 13 menu words; Helm reduces velocity to scalar speed and publishes throttle, pips,
flight and autopilot status; Tactical publishes alert, engagement active state, and presence of
weapon, launcher and point-defense mounts; Science publishes array count and console selection;
Captain publishes alert, shared viewer state and optional public kinematic speed; Damage Control
publishes public alert and marks unavailable hull/repair figures as seat-required; Viewscreen
publishes shared wall-viewer mode, signal, zoom, tracking and six camera sector states. No Helm
keypad or destination, Tactical phase or target, Science contact, actor, component identity,
shield state, or private seat projection enters a physical update.

`BridgeStationBlockEntity` owns the fixed-width snapshot. It sends a vanilla block-entity update
at most once every 20 server ticks when changed, with a 100-tick heartbeat. The update tag holds
only the 13 words and server tick. A malformed or missing payload, lost binding or missing status
source clears the readout. A client treats a linked snapshot older than 140 ticks as stale and
hides its numeric values. No command, lease, or client-to-server packet is added.

All seven station types register the shared renderer. It draws a shallow full-bright, role-colored
readout on the monitor's own front glass, rotated with `facing`. The small rotating hull image is
made from actual occupied ship-local blocks visible in bounded client chunk scans; unloaded chunks
show `PARTIAL` rather than an invented complete hull. The scan is shared by nearby monitors, capped
per tick and per cache, and released on disconnect or retirement. This image is decorative client
geometry, never server-authoritative damage or sensor data. The reactor's `ceilingWatts` is labelled
**OUTPUT CEILING** because actual utilization is absent from that public source. All presentation
is bounded to the monitor face.

## Verification and limits

`BridgeMonitorStateTest` covers exact width, defensive copying, change coalescing, heartbeat and
clearing. `BridgeMonitorWordsTest` checks the role whitelist and unbound reset.
`BridgeMonitorRendererOrientationTest` checks all four front normals with the actual quaternion
and freshness boundary. `ShipMonitorHullTest` checks the bounded actual-block projection. An
integrated source-tree preview captured all seven faces, Engineering responding to ordinary
commands, and the actual hull responding to a placed and broken block. The isolated screens-only
candidate still needs its own real-client verification before acceptance.
