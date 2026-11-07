# Regression candidate: 2026-11-07_083903

Replay it in a game with the same starting conditions (see steps.md): open the Bug Recorder and press Replay Latest after putting this folder's recording.json in `voidcraft/bug-reports/`, or start the client with `-Dvoidcraft.bugReplay=<path>/recording.json`. The live harness is `BUG_REPLAY=<path>/recording.json scripts/bug-recorder-smoke.sh`.

The outcome chain recorded (a fix should change at least the marked step's line):

1. use.block (no server outcome)
2. button submit voidcraft:targeting.select_target ACCEPTED -> APPLIED
3. button submit voidcraft:weapon.request_fire ACCEPTED -> REJECTED COMPONENT_UNAVAILABLE | fire fire FireResult[sequence=#, mount=WEAPON, slot=#, outcome=REFUSED, refusal=Optional[OUT_OF_ARC], cooldownSeconds=#, relation=NONE, contact=Optional.empty, face=Optional.empty, absorbed=#, faceCollapsed=false, blocksDamaged=#, blocksDestroyed=#, componentsHit=#, mountFacing=Optional.empty, offAxisDegrees=#, rangeMetres=#, maxRangeMetres=#]
4. button submit voidcraft:launcher.request_launch ACCEPTED -> APPLIED | fire fire FireResult[sequence=#, mount=LAUNCHER, slot=#, outcome=LAUNCHED, refusal=Optional.empty, cooldownSeconds=#, relation=DESIGNATED, contact=Optional[contact#], face=Optional.empty, absorbed=#, faceCollapsed=false, blocksDamaged=#, blocksDestroyed=#, componentsHit=#, mountFacing=Optional.empty, offAxisDegrees=#, rangeMetres=#, maxRangeMetres=#] | fire fire FireResult[sequence=#, mount=LAUNCHER, slot=#, outcome=HIT_SHIELD, refusal=Optional.empty, cooldownSeconds=#, relation=DESIGNATED, contact=Optional[contact#], face=Optional[AFT], absorbed=#, faceCollapsed=true, blocksDamaged=#, blocksDestroyed=#, componentsHit=#, mountFacing=Optional.empty, offAxisDegrees=#, rangeMetres=#, maxRangeMetres=#]
5. screen.close (no server outcome)
6. use.block (no server outcome)
7. button submit voidcraft:helm.set_intent ACCEPTED -> APPLIED
8. button submit voidcraft:helm.set_intent ACCEPTED -> APPLIED
9. screen.close (no server outcome)
10. use.block (no server outcome)
11. button submit voidcraft:weapon.request_fire ACCEPTED -> APPLIED | fire fire FireResult[sequence=#, mount=WEAPON, slot=#, outcome=HIT_SHIELD, refusal=Optional.empty, cooldownSeconds=#, relation=UNIDENTIFIED, contact=Optional.empty, face=Optional[AFT], absorbed=#, faceCollapsed=false, blocksDamaged=#, blocksDestroyed=#, componentsHit=#, mountFacing=Optional.empty, offAxisDegrees=#, rangeMetres=#, maxRangeMetres=#]
12. button submit voidcraft:weapon.request_fire ACCEPTED -> APPLIED | fire fire FireResult[sequence=#, mount=WEAPON, slot=#, outcome=HIT_SHIELD, refusal=Optional.empty, cooldownSeconds=#, relation=UNIDENTIFIED, contact=Optional.empty, face=Optional[AFT], absorbed=#, faceCollapsed=false, blocksDamaged=#, blocksDestroyed=#, componentsHit=#, mountFacing=Optional.empty, offAxisDegrees=#, rangeMetres=#, maxRangeMetres=#]
13. screen.close (no server outcome)
