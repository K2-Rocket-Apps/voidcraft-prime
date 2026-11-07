# Replay comparison

- Original: 2026-11-07_083903
- Replay: 2026-11-07_084054

Observed outcome chains matched on 13 of 13 actions on this run.

**Determinism: not claimed.** A match on one run is evidence that the steps reproduce the outcome, not proof that it always happens. Not verified:

- Ship pose, velocity, power, damage and component state at the start are not restored by a replay; only the player's position and look are.
- Other players, automation, scenarios and the ship computer act on their own timing and are not recorded.
- Timing is kept to the client tick; server ticks between actions can differ on a replay.
- 3 withheld payloads (Lumen) were sent and are not replayed or counted as steps.

1. MATCH - Right-click voidcraft:tactical_console at -28665854 130 12290063 (face north), standing at 66.500 -57.000 -240.900 looking 0.00 37.39
2. MATCH - In TacticalConsoleScreen (voidcraft:tactical console, station station#3, ship#2), press button 37
3. MATCH - In TacticalConsoleScreen (voidcraft:tactical console, station station#3, ship#2), press button 32
4. MATCH - In TacticalConsoleScreen (voidcraft:tactical console, station station#3, ship#2), press button 33
5. MATCH - Close TacticalConsoleScreen
6. MATCH - Right-click voidcraft:helm_console at -28665858 130 12290063 (face north), standing at 62.500 -57.000 -240.900 looking 0.00 37.39
7. MATCH - In HelmConsoleScreen (voidcraft:helm console, station station#2, ship#2), press button 18
8. MATCH - In HelmConsoleScreen (voidcraft:helm console, station station#2, ship#2), press button 19
9. MATCH - Close HelmConsoleScreen
10. MATCH - Right-click voidcraft:tactical_console at -28669952 129 12290045 (face north), standing at 60.500 -60.000 -303.501 looking -0.00 28.15
11. MATCH - In TacticalConsoleScreen (voidcraft:tactical console, station station#1, ship#1), press button 32
12. MATCH - In TacticalConsoleScreen (voidcraft:tactical console, station station#1, ship#1), press button 32
13. MATCH - Close TacticalConsoleScreen
