# Reproduction steps: 2026-11-07_084210

Starting conditions:
- Player Pilot in minecraft:overworld at 66.50 -56.97 -240.91, looking -0.0 37.4, creative, vehicle none
- Station sessions: none
- Spawned ships: no spawned ships; /voidcraftdev ship spawn <endeavour|endeavour2|drone|strake|halcyon|tempest|bastion>

1. Right-click voidcraft:tactical_console at -28665854 130 12290063 (face north), standing at 66.501 -56.969 -240.915 looking -0.02 37.39  [t=29.18s, 584 ticks after the previous step]
   -> screen opened: TacticalConsoleScreen
2. In TacticalConsoleScreen (voidcraft:tactical console, station station#3, ship#2), press button 37  [t=31.24s, 41 ticks after the previous step]
   - server: voidcraft:targeting.select_target: submit ACCEPTED, drained APPLIED
3. In TacticalConsoleScreen (voidcraft:tactical console, station station#3, ship#2), press button 32  [t=43.33s, 242 ticks after the previous step]
   - server: voidcraft:weapon.request_fire: submit ACCEPTED, drained REJECTED COMPONENT_UNAVAILABLE
   - server: fire result (by order): FireResult[sequence=16, mount=WEAPON, slot=1, outcome=REFUSED, refusal=Optional[OUT_OF_ARC], cooldownSeconds=0, relation=NONE, contact=Optional.empty, face=Optional.empty, absorbed=0, faceCollapsed=false, blocksDamaged=0, blocksDestroyed=0, componentsHit=0, mountFacing=Optional.empty, offAxisDegrees=-1, rangeMetres=-1, maxRangeMetres=0]
4. In TacticalConsoleScreen (voidcraft:tactical console, station station#3, ship#2), press button 33  [t=48.39s, 101 ticks after the previous step]
   - server: voidcraft:launcher.request_launch: submit ACCEPTED, drained APPLIED
   - server: fire result (by order): FireResult[sequence=17, mount=LAUNCHER, slot=1, outcome=LAUNCHED, refusal=Optional.empty, cooldownSeconds=0, relation=DESIGNATED, contact=Optional[contact#1], face=Optional.empty, absorbed=0, faceCollapsed=false, blocksDamaged=0, blocksDestroyed=0, componentsHit=0, mountFacing=Optional.empty, offAxisDegrees=-1, rangeMetres=-1, maxRangeMetres=0]
   - server: fire result (by order): FireResult[sequence=17, mount=LAUNCHER, slot=1, outcome=HIT_SHIELD, refusal=Optional.empty, cooldownSeconds=0, relation=DESIGNATED, contact=Optional[contact#1], face=Optional[AFT], absorbed=1000, faceCollapsed=true, blocksDamaged=0, blocksDestroyed=0, componentsHit=0, mountFacing=Optional.empty, offAxisDegrees=-1, rangeMetres=-1, maxRangeMetres=0]
5. Close TacticalConsoleScreen  [t=53.45s, 101 ticks after the previous step]
