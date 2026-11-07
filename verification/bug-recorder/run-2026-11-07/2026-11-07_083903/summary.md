# Bug report 2026-11-07_083903

## Expected versus observed

- Incident 1 at 90.79s (after action 13)
  - Expected: the beam fires and the console says HIT
  - Observed: nothing obvious happened at the plate console

## What the server refused

- Step 3: voidcraft:weapon.request_fire: submit ACCEPTED, drained REJECTED COMPONENT_UNAVAILABLE

## Warnings and errors logged

None from the server.

## Recording

- Scope: NORMAL
- Events: 303, dropped 0
- Server trace: received
- minecraft: 1.20.1
- voidcraft: 0.1.0
- loader: 0.17.2
- mods: 62
- development: true
- java: 17.0.20.1
- os: Linux 6.18.44-fc-v310
- server: remote
- render_distance: 12
- window: 1280x720
- player_start: minecraft:overworld 66.500 -57.000 -240.900 0.00 37.39
- system_properties: voidcraft.devCommands= voidcraft.bridgeDiagnostics=

## What this recording cannot establish

- Ship pose, velocity, power, damage and component state at the start are not restored by a replay; only the player's position and look are.
- Other players, automation, scenarios and the ship computer act on their own timing and are not recorded.
- Timing is kept to the client tick; server ticks between actions can differ on a replay.
- 3 withheld payloads (Lumen) were sent and are not replayed or counted as steps.
