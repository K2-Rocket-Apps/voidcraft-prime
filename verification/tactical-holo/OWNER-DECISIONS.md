# Tactical decisions for the owner

The bridge demo controls appearance and animation. Minecraft controls every order and result.
The references below are the handoff's Voidcraft master plan and Voidcraft Codex Pro – what it builds.
These are differences to decide, with no proposed changes to combat baked into the UI.

| What the demo shows | What Minecraft does on the Tactical branch | What the plan says |
|---|---|---|
| FIRE continues a volley. Follow-up choices can fire again. | Each manual press sends one bearing-bank request. ENGAGE ALL is its own server order. [Optional firing code](https://github.com/K2-Rocket-Apps/voidcraft-prime/commit/15000d51dad34da2026548ff4b1fb0b8decc060a) is isolated for a keep or drop decision. | B8 calls for real server orders. The checklist specifies FIRE and targeting modes, without requiring a client repeat timer. |
| The simulator uses a fixed low-health cutoff and spreads damage to nearby parts. | The targeting service treats an exact zero reading as down. The seat does not receive a working threshold for each part. A hit reply alone cannot prove damage to the picked cell. | §5 and B8 define Disable by working health and Destroy by actual removal. §19 explicitly identifies the neighbouring damage as a demo shortcut. |
| An offline ship can be finished, repaired or replaced on cue. | Whole-ship destruction requires confirmation. A lost sensor row cannot prove destruction. Tactical has no instant repair or enemy spawning order. | The checklist requires a second DESTROY SHIP press, excludes simulator controls and keeps targeting and guidance server-side. |
| Each part has a health percentage, a working state and a precise live location. | DEEP reports up to 16 base parts with raw hit points, plus up to 128 detail rows with percentages. Neither identifies the power output of an individual reactor. | The checklist wants every part and its health. B7 and B16 require disclosed observations, bounded packets and no live private damage feed. |
| The exact ship, all internal blocks, labels, shield and crew information are visible together. | The seat gets a silhouette, selected markers and permitted facts. Names, frequencies, crew and shield readings can be absent or banded. The cut cannot reveal unscanned internals. | B7, B8 and B16 constrain the checklist's full readout and capital-ship detail. Respect sensor permissions at every zoom. |
| A camera can always show the exact impact and its victim. | The client can follow a disclosed target and draw confirmed effects. Some bank replies have counts without a struck cell or direction. | The Tactical checklist requires a sensor picture with distance degradation and blind spots. No invisible enemy camera or invented hit location. |
| Map and fleet scenes have a fixed cast, positions and cooperative ships. | Real contacts, bearings, ranges, membership, permissions and accepted orders determine what appears. | B11 and B19 describe a shared sensor map. B16 keeps observer identity local. The Fleet checklist requires consent and covers other stations and warp separately. |
| Six numbered pages and eight system tiles. | Page shortcuts and live system picks share the Tactical input surface. Key 6 opens FLEET. | B7 and B11 describe five quick systems on 6 through 0 plus bracket stepping. The checklist also wants the five on other seats. Key 6 cannot do both in the same context. |
| The new bridge look, motion, clicks and sounds are the reference. | The new Tactical renderer uses bridge shaders. CLASSIC is separate. Reduced motion and flash settings can suppress effects. Controls stay silent. | Earlier B4 and B8 refer to old chrome and shared rendering. B15, B19 and the checklist require accessibility and a broader hologram rollout. The current instruction limits this work to Tactical and leaves Captain alone. |

## Optional firing commit

- A manual start can request further bearing-bank volleys when a fresh lock, matching target and aim, ready banks and server replies permit. Minimum gaps are 170 ms for whole-ship Disable and 70–170 ms for other selections.
- NOW HER, WHOLE SHIP and DESTROY IT can resume a matching confirmed order within two seconds. The explicit Destroy path can request a shot at an already offline selection.
- HOLD, an intervening order, lost lock, stale observations, missing replies, refusals or completion stop the sequence. This commit includes no server damage, weapon cooldown or guidance changes.
