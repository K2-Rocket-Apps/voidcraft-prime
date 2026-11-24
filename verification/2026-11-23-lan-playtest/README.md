# Two-client LAN playtest — 2026-11-23

Owner-supplied logs from two Minecraft clients on the same laptop. The Prism client hosted an integrated server
opened to LAN; the Modrinth client joined it. These are the complete original files, with their original names.

| File | Role | Log-local time span | Lines | Bytes | SHA-256 |
|---|---|---|---:|---:|---|
| [latest.log](latest.log) | Prism host client and integrated server (`hjkdhwjkla`) | 21:40:27–22:22:52 | 6,394 | 870,708 | `a75f866cc98e70c183e6a9c46c0ad71e61440214e31d15a996e3b3b3e011befe` |
| [launcher_log.txt](launcher_log.txt) | Joining Modrinth client (`kihi2024`) | 21:38:20–22:22:56 | 988 | 144,467 | `7ff6543d43f779cea71196e5950cfa7d885274a7453726533a123791353a2d66` |

Both logs identify Voidcraft commit `4bec8b778bf46c7a5bda6e89fae1a26f1437b324`, Minecraft 1.20.1,
Valkyrien Skies 2.4.11, Fabric API 0.92.5+1.20.1, GeckoLib 4.8.5 and Java 17. The clients use different
Fabric Loader versions (host 0.20.1, guest 0.19.3); no causal attribution is made to that difference.
Timestamps below are those printed by the logs, without a timezone conversion.

## Evidence map

| Incident | Location and interpretation |
|---|---|
| Server crash | Host 22:22:52: `decompression packet exceeds byte budget`, beginning at `DecompressionStatePacket.write`. The separate crash-report file was not supplied. |
| Missing client floor after warp | Arrival windows at 22:06:23, 22:06:41 and 22:08:02, followed by `CHUNK_MISSING` and repeated server `UNREADABLE` gravity releases. |
| Crew transform disagreement | Twelve `WARP-REPLACE` events, including the 22:01:15 displacement and `DISAGREES` diagnostic. A replacement distance is not proof the player permanently travelled that distance. |
| Server stalls and chunk pressure | Eleven `Can't keep up!` warnings; the largest reported backlog is 17,668 ms at 22:09:13. Backlog is not a measurement of one individual tick. |
| Slow-motion timing | Simulation rate 0.1 from 21:54:14 to 21:55:55, with 404 actuator-expiry warnings strictly between the rate-change commands. Separate normal-rate stalls also occur. |
| Space bay stall | Strake ship 14, bay 1, 22:10:59–22:15:42: stroke remains 0/104 with repeated pressure-interlock refusals. The internal pump refusal branch is not logged. |
| Planet persistence admission | Host 21:41:37: planet binding durability unavailable. The underlying storage exception is omitted, so a Windows-specific cause is unconfirmed. |
| Invisible hulls and long terrain screen | Owner reports supported by related transition/chunk symptoms, but these logs do not establish a full render-mesh cause or an uninterrupted five-minute receiving-screen lifetime. |

## Boundaries of this evidence

The later report of sustained Strake fire at an ascending Bastion, followed by projectiles disappearing immediately
after leaving their weapons, happened after these files were supplied. These two logs are **not a recording of that
later incident**. Its exact dimension, muzzle altitude and server removal reason are not present here. The weapon
issues distinguish production-code defects and controlled regression evidence from an unrecorded live reproduction.

The files also contain caught ship-removal cleanup exceptions, post-despawn physics-frame noise and startup messages.
Those lines are not each a separate confirmed gameplay defect. Existing fixes and their documented limitations must
be checked before attributing a new incident to an older issue.

This directory preserves evidence only. No production behavior is changed. The pull request and linked bug issues
record the investigation scope, source references, remaining uncertainty and acceptance criteria.
