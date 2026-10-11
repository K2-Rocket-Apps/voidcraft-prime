# ADR-0114: Explicit thruster plume publication origin

- Status: Accepted
- Date: 2026-10-09
- Implements: Issue #426; corrects Issue #157 / ADR-0042's coordinate projection
- Pull request: [#459](https://github.com/K2-Rocket-Apps/voidcraft-prime/pull/459)

## Context

Placed actuator descriptors carry raw ship-model block coordinates. Valkyrien Skies places real
ships in a shipyard around tens of millions of metres on those axes. The plume projector treated
those raw coordinates as offsets from the ship origin, checked them against its signed-short
wire span, and silently omitted visible burns. The renderer and audio correctly used the raw
model-to-world matrix, so changing only the projector would move the effects away from the hull.
The current model/mass anchor can also move after a block edit while a client holds old samples.

## Decision

The server chooses a quarter-metre-grid model anchor when a ship incarnation first needs plume
projection. That origin remains fixed for that incarnation and engine identity, including across
mass edits. Raw actuator centres minus that anchor are bounded and quantized before publication.
The anchor cache checks both ShipHandle epoch and engine identity, retires immediately, and drops
inactive entries after the existing client-staleness horizon. Identity changes clear the delivery
cursor; ordinary tick cadence, brightest-plume caps and disclosure decisions remain unchanged.

Wire version 1 carries one explicit raw model anchor per ship publication, exactly on the quarter
grid: signed int32 X/Z and signed int16 Y. X/Z are bounded to Minecraft's 30-million-metre span;
Y is bounded to 8191.75 metres, well beyond Minecraft's build-height span. Nonfinite and off-grid
origins cannot be encoded. Unknown versions and out-of-bound anchors are rejected and drained.
The header is 20 bytes (version, ship id, anchor,
count), versus 9 previously; each plume remains 11 bytes. Byte caps and the conservative six-ship
capital bandwidth measurement include this cost, keeping its existing 4.2 KiB/s allowance:
six full twelve-plume ships at the maximum 4 Hz cost 4.1953125 KiB/s including framing.
Old wire layouts are not accepted under version 1.

The client retains the transmitted origin with live and fading samples. Both rendering and audio
use a safely owned copy of the current raw model-to-world matrix translated by that retained
origin. Interest checks reconstruct the raw point with the same origin before the Ship API frame
maps it into world space. No receiver substitutes the current mass anchor. A replacement origin
discards old fades and resets only that ship's sound, preventing old offsets being reinterpreted.

Thrust axes, quarter-metre point resolution, magnitude, impairment, packet cadence and disclosure
remain unchanged. The existing 0.55-metre exhaust offset is applied once by geometry. No actuator
force point, propulsion mechanics, dependency or Valkyrien Skies boundary changes.

## Verification

Tests exercise an actual shipyard-scale descriptor, explicit-anchor codec roundtrip and malformed
anchor/version refusal, rotated/translated current render mapping after mass-anchor changes,
interest reconstruction, retained client origins and replacement fades/audio, epoch/engine-map
invalidation, and the existing packet/cadence/geometry/bandwidth suites. The implementing issue's
real-client harness must additionally receive the production plume stream from a real Helm burn.
