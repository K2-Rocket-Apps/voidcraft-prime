# Issue #133 — placed search and survey arrays

This directory states what the Issue #133 evidence establishes and where each kind of run ends.

| Evidence | What it proves |
| --- | --- |
| `SensorDiscoveryRulesTest` | Both block ids author their configured component type, exact facing-derived axis, active/default state, and no-facing refusal. |
| `SensorArrayPlacementIntegrationTest` | Through `FakeShipWorld`, actual block mutation, bounded discovery, actual power topology/allocation, and the real sweep: position and facing change sensing; disconnected arrays are silent; break/reload behave correctly; placed and fixture records give the same contact tier/confidence/depth; Science and Tactical preserve their disclosure boundary. |
| `SensorBlockRegistrationTest` and `ClientAssetCompletenessTest` | The production root registers both blocks/items and every asset/language reference resolves. |
| `SensorScaleTest` | Existing sensor work remains bounded by arrays and candidates rather than hull block count. |
| `scripts/block-built-sensor-smoke.sh` | A real dedicated server and real Valkyrien Skies hull register the two placed blocks with their cell, forward axis, provenance, sensor/power invalidations, and a placed power trunk. |
| [`capture.sh`](capture.sh) and [`captures/`](captures) | A real development client places both blocks at their authored facing, rejects missing baked models, `missingno` sprites, and raw translation keys, then writes the two world and two selected-item frames below. |

## Real-client capture

The committed frames were captured on 2026-09-24 on Windows 11, Java 17, Minecraft 1.20.1, with
the Fabric development client. The harness creates an isolated superflat creative world, asks the
real client to place both registered blocks, reads their baked models and translated names, then
uses Minecraft's own `Screenshot.grab` callback. It logs `DONE` only after every screenshot write
has completed.

| Frame | What it shows |
| --- | --- |
| [`world-search_array.png`](captures/world-search_array.png) | The north-facing placed Search Array's emitted teal face. |
| [`world-survey_array.png`](captures/world-survey_array.png) | The east-facing placed Survey Array's distinct gold point-defense-derived treatment. |
| [`world-both-arrays.png`](captures/world-both-arrays.png) | Both independently registered blocks in one real world. |
| [`name-search_array.png`](captures/name-search_array.png) | The selected Search Array item and translated name. |
| [`name-survey_array.png`](captures/name-survey_array.png) | The selected Survey Array item and translated name. |
| [`shots.txt`](captures/shots.txt) | The exact harness events, resolved-model checks, image callbacks, and local verification mode. |

Run `verification/issue-133-sensor-arrays/capture.sh` to recreate the evidence. It restores its
temporary client-bootstrap hook on every exit path. The default run honours Gradle dependency
verification. This Windows host's committed verification metadata is missing the Windows LWJGL
natives, so this capture used the explicit local-only
`SENSOR_ARRAY_PREVIEW_SKIP_DEPENDENCY_VERIFICATION=1` override; it does not update or write any
protected metadata, lock, or verification file.

## Manual client check

Start a development client with `-Dvoidcraft.devCommands=true`, create or assemble a hull, and place
one `voidcraft:search_array[facing=north]` and one
`voidcraft:survey_array[facing=north]`. Confirm that both appear in the Redstone creative tab.
Rotate a dish and confirm `/voidcraftdev inspect component <ship>` reports the matching
`forward=(...)`; breaking it must remove that line.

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
and capture harness cover rendering. No capture asserts a client-decided contact, because the
client never decides one.
