# Issue #133 — placed search and survey arrays

This directory states what the Issue #133 evidence establishes and where each kind of run ends.

| Evidence | What it proves |
| --- | --- |
| `SensorDiscoveryRulesTest` | Both block ids author their configured component type, exact facing-derived axis, active/default state, and no-facing refusal. |
| `SensorArrayPlacementIntegrationTest` | Through `FakeShipWorld`, actual block mutation, bounded discovery, actual power topology/allocation, and the real sweep: position and facing change sensing; disconnected arrays are silent; break/reload behave correctly; placed and fixture records give the same contact tier/confidence/depth; Science and Tactical preserve their disclosure boundary. |
| `SensorBlockRegistrationTest` and `ClientAssetCompletenessTest` | The production root registers both blocks/items and every asset/language reference resolves. |
| `SensorScaleTest` | Existing sensor work remains bounded by arrays and candidates rather than hull block count. |
| `scripts/block-built-sensor-smoke.sh` | A real dedicated server and real Valkyrien Skies hull register the two placed blocks with their cell, forward axis, provenance, sensor/power invalidations, and a placed power trunk. |

## Manual client check

Start a development client with `-Dvoidcraft.devCommands=true`, create or assemble a hull, and place
one `voidcraft:search_array[facing=north]` and one
`voidcraft:survey_array[facing=north]`. Confirm that both have a distinct model and translated item
name in the Redstone creative tab. Rotate a dish and confirm `/voidcraftdev inspect component <ship>`
reports the matching `forward=(...)`; breaking it must remove that line.

For a contact picture, seat Science and Tactical observers on the same powered ship with a target
inside the respective arc. The survey dish may earn an analysis; Science's permitted physical
inventory must not become visible to Tactical merely because a block was placed. This is a visual
check of the live console. The role-scoped assertion itself is automated in
`SensorArrayPlacementIntegrationTest` using the real `KnowledgeLedger`, `SensorSweep`, and
disclosure reduction.

## Limits

The dedicated smoke intentionally has no player entity and cannot manufacture a station session or
claim it inspected a client console. It proves real server registration and discovery; the
integration suite proves the server-authoritative per-observer contact path; the client asset gate
and manual client check cover rendering. No capture asserts a client-decided contact, because the
client never decides one.
