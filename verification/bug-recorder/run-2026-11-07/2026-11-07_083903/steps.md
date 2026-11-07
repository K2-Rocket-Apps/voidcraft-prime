# Reproduction steps: 2026-11-07_083903

Starting conditions:
- Player Pilot in minecraft:overworld at 66.50 -57.00 -240.90, looking 0.0 37.4, creative, vehicle none
- Station sessions: none
- Spawned ships: no spawned ships; /voidcraftdev ship spawn <endeavour|endeavour2|drone|strake|halcyon|tempest|bastion>

1. Right-click voidcraft:tactical_console at -28665854 130 12290063 (face north), standing at 66.500 -57.000 -240.900 looking 0.00 37.39  [t=26.17s, 524 ticks after the previous step]
   -> screen opened: TacticalConsoleScreen
2. In TacticalConsoleScreen (voidcraft:tactical console, station station#3, ship#2), press button 37  [t=28.17s, 40 ticks after the previous step]
   - server: voidcraft:targeting.select_target: submit ACCEPTED, drained APPLIED
3. In TacticalConsoleScreen (voidcraft:tactical console, station station#3, ship#2), press button 32  [t=40.23s, 241 ticks after the previous step]
   - server: voidcraft:weapon.request_fire: submit ACCEPTED, drained REJECTED COMPONENT_UNAVAILABLE
   - server: fire result (by order): FireResult[sequence=2, mount=WEAPON, slot=1, outcome=REFUSED, refusal=Optional[OUT_OF_ARC], cooldownSeconds=0, relation=NONE, contact=Optional.empty, face=Optional.empty, absorbed=0, faceCollapsed=false, blocksDamaged=0, blocksDestroyed=0, componentsHit=0, mountFacing=Optional.empty, offAxisDegrees=-1, rangeMetres=-1, maxRangeMetres=0]
4. In TacticalConsoleScreen (voidcraft:tactical console, station station#3, ship#2), press button 33  [t=45.30s, 102 ticks after the previous step]
   - server: voidcraft:launcher.request_launch: submit ACCEPTED, drained APPLIED
   - server: fire result (by order): FireResult[sequence=3, mount=LAUNCHER, slot=1, outcome=LAUNCHED, refusal=Optional.empty, cooldownSeconds=0, relation=DESIGNATED, contact=Optional[contact#1], face=Optional.empty, absorbed=0, faceCollapsed=false, blocksDamaged=0, blocksDestroyed=0, componentsHit=0, mountFacing=Optional.empty, offAxisDegrees=-1, rangeMetres=-1, maxRangeMetres=0]
   - server: fire result (by order): FireResult[sequence=3, mount=LAUNCHER, slot=1, outcome=HIT_SHIELD, refusal=Optional.empty, cooldownSeconds=0, relation=DESIGNATED, contact=Optional[contact#1], face=Optional[AFT], absorbed=1000, faceCollapsed=true, blocksDamaged=0, blocksDestroyed=0, componentsHit=0, mountFacing=Optional.empty, offAxisDegrees=-1, rangeMetres=-1, maxRangeMetres=0]
5. Close TacticalConsoleScreen  [t=50.35s, 100 ticks after the previous step]
6. Right-click voidcraft:helm_console at -28665858 130 12290063 (face north), standing at 62.500 -57.000 -240.900 looking 0.00 37.39  [t=54.40s, 82 ticks after the previous step]
   -> screen opened: HelmConsoleScreen
7. In HelmConsoleScreen (voidcraft:helm console, station station#2, ship#2), press button 18  [t=57.42s, 59 ticks after the previous step]
   - server: voidcraft:helm.set_intent: submit ACCEPTED, drained APPLIED
8. In HelmConsoleScreen (voidcraft:helm console, station station#2, ship#2), press button 19  [t=61.48s, 81 ticks after the previous step]
   - server: voidcraft:helm.set_intent: submit ACCEPTED, drained APPLIED
9. Close HelmConsoleScreen  [t=65.51s, 81 ticks after the previous step]
10. Right-click voidcraft:tactical_console at -28669952 129 12290045 (face north), standing at 60.500 -60.000 -303.501 looking -0.00 28.15  [t=70.60s, 102 ticks after the previous step]
   -> screen opened: TacticalConsoleScreen
11. In TacticalConsoleScreen (voidcraft:tactical console, station station#1, ship#1), press button 32  [t=73.66s, 61 ticks after the previous step]
   - server: voidcraft:weapon.request_fire: submit ACCEPTED, drained APPLIED
   - server: fire result (by order): FireResult[sequence=6, mount=WEAPON, slot=1, outcome=HIT_SHIELD, refusal=Optional.empty, cooldownSeconds=0, relation=UNIDENTIFIED, contact=Optional.empty, face=Optional[AFT], absorbed=250, faceCollapsed=false, blocksDamaged=0, blocksDestroyed=0, componentsHit=0, mountFacing=Optional.empty, offAxisDegrees=-1, rangeMetres=-1, maxRangeMetres=128]
12. In TacticalConsoleScreen (voidcraft:tactical console, station station#1, ship#1), press button 32  [t=79.73s, 121 ticks after the previous step]
   - server: voidcraft:weapon.request_fire: submit ACCEPTED, drained APPLIED
   - server: fire result (by order): FireResult[sequence=7, mount=WEAPON, slot=1, outcome=HIT_SHIELD, refusal=Optional.empty, cooldownSeconds=0, relation=UNIDENTIFIED, contact=Optional.empty, face=Optional[AFT], absorbed=250, faceCollapsed=false, blocksDamaged=0, blocksDestroyed=0, componentsHit=0, mountFacing=Optional.empty, offAxisDegrees=-1, rangeMetres=-1, maxRangeMetres=128]
13. Close TacticalConsoleScreen  [t=85.75s, 121 ticks after the previous step]
   >> BUG MARKED (incident 1) at 90.79s: expected "the beam fires and the console says HIT", observed "nothing obvious happened at the plate console"
