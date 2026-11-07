# Reproduction steps: 2026-11-07_084054

Starting conditions:
- Player Pilot in minecraft:overworld at 66.50 -56.99 -240.91, looking -0.0 37.4, creative, vehicle none
- Station sessions: none
- Spawned ships: no spawned ships; /voidcraftdev ship spawn <endeavour|endeavour2|drone|strake|halcyon|tempest|bastion>

1. Right-click voidcraft:tactical_console at -28665854 130 12290063 (face north), standing at 66.500 -56.985 -240.914 looking 0.00 37.39  [t=1.04s, 21 ticks after the previous step]
   -> screen opened: TacticalConsoleScreen
2. In TacticalConsoleScreen (voidcraft:tactical console, station station#3, ship#2), press button 37  [t=3.09s, 41 ticks after the previous step]
   - server: voidcraft:targeting.select_target: submit ACCEPTED, drained APPLIED
3. In TacticalConsoleScreen (voidcraft:tactical console, station station#3, ship#2), press button 32  [t=13.13s, 201 ticks after the previous step]
   - server: voidcraft:weapon.request_fire: submit ACCEPTED, drained REJECTED COMPONENT_UNAVAILABLE
   - server: fire result (by order): FireResult[sequence=9, mount=WEAPON, slot=1, outcome=REFUSED, refusal=Optional[OUT_OF_ARC], cooldownSeconds=0, relation=NONE, contact=Optional.empty, face=Optional.empty, absorbed=0, faceCollapsed=false, blocksDamaged=0, blocksDestroyed=0, componentsHit=0, mountFacing=Optional.empty, offAxisDegrees=-1, rangeMetres=-1, maxRangeMetres=0]
4. In TacticalConsoleScreen (voidcraft:tactical console, station station#3, ship#2), press button 33  [t=18.33s, 103 ticks after the previous step]
   - server: voidcraft:launcher.request_launch: submit ACCEPTED, drained APPLIED
   - server: fire result (by order): FireResult[sequence=10, mount=LAUNCHER, slot=1, outcome=LAUNCHED, refusal=Optional.empty, cooldownSeconds=0, relation=DESIGNATED, contact=Optional[contact#1], face=Optional.empty, absorbed=0, faceCollapsed=false, blocksDamaged=0, blocksDestroyed=0, componentsHit=0, mountFacing=Optional.empty, offAxisDegrees=-1, rangeMetres=-1, maxRangeMetres=0]
   - server: fire result (by order): FireResult[sequence=10, mount=LAUNCHER, slot=1, outcome=HIT_SHIELD, refusal=Optional.empty, cooldownSeconds=0, relation=DESIGNATED, contact=Optional[contact#1], face=Optional[AFT], absorbed=1000, faceCollapsed=true, blocksDamaged=0, blocksDestroyed=0, componentsHit=0, mountFacing=Optional.empty, offAxisDegrees=-1, rangeMetres=-1, maxRangeMetres=0]
5. Close TacticalConsoleScreen  [t=23.36s, 101 ticks after the previous step]
6. Right-click voidcraft:helm_console at -28665858 130 12290063 (face north), standing at 62.500 -56.977 -240.900 looking 0.00 37.39  [t=28.00s, 94 ticks after the previous step]
   -> screen opened: HelmConsoleScreen
7. In HelmConsoleScreen (voidcraft:helm console, station station#2, ship#2), press button 18  [t=31.06s, 60 ticks after the previous step]
   - server: voidcraft:helm.set_intent: submit ACCEPTED, drained APPLIED
8. In HelmConsoleScreen (voidcraft:helm console, station station#2, ship#2), press button 19  [t=35.14s, 82 ticks after the previous step]
   - server: voidcraft:helm.set_intent: submit ACCEPTED, drained APPLIED
9. Close HelmConsoleScreen  [t=39.25s, 82 ticks after the previous step]
10. Right-click voidcraft:tactical_console at -28669952 129 12290045 (face north), standing at 60.500 -60.000 -303.501 looking -0.00 28.15  [t=44.91s, 114 ticks after the previous step]
   -> screen opened: TacticalConsoleScreen
11. In TacticalConsoleScreen (voidcraft:tactical console, station station#1, ship#1), press button 32  [t=48.00s, 62 ticks after the previous step]
   - server: voidcraft:weapon.request_fire: submit ACCEPTED, drained APPLIED
   - server: fire result (by order): FireResult[sequence=13, mount=WEAPON, slot=1, outcome=HIT_SHIELD, refusal=Optional.empty, cooldownSeconds=0, relation=UNIDENTIFIED, contact=Optional.empty, face=Optional[AFT], absorbed=250, faceCollapsed=false, blocksDamaged=0, blocksDestroyed=0, componentsHit=0, mountFacing=Optional.empty, offAxisDegrees=-1, rangeMetres=-1, maxRangeMetres=128]
12. In TacticalConsoleScreen (voidcraft:tactical console, station station#1, ship#1), press button 32  [t=54.10s, 122 ticks after the previous step]
   - server: voidcraft:weapon.request_fire: submit ACCEPTED, drained APPLIED
   - server: fire result (by order): FireResult[sequence=14, mount=WEAPON, slot=1, outcome=HIT_SHIELD, refusal=Optional.empty, cooldownSeconds=0, relation=UNIDENTIFIED, contact=Optional.empty, face=Optional[AFT], absorbed=250, faceCollapsed=false, blocksDamaged=0, blocksDestroyed=0, componentsHit=0, mountFacing=Optional.empty, offAxisDegrees=-1, rangeMetres=-1, maxRangeMetres=128]
13. Close TacticalConsoleScreen  [t=60.23s, 122 ticks after the previous step]
