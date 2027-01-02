# The Halcyon as a fighter

`/voidcraftdev scenario halcyon-fighter [arcade|simlite|dogfight]` (Arcade when none is named)
puts you straight in the pilot's seat of a Halcyon that flies by a fighter flight model of her own ([ADR-0196](decisions/0196-a-fighter-flight-model-for-the-halcyon.md)). No other ship, and no
other Halcyon, flies by it. It needs `-Dvoidcraft.devCommands=true` and operator level 4 (cheats on, in singleplayer).
She is built in open space beside the Cradle Field. `/voidcraftdev scenario stop` takes her away and puts you back.

## Flying

| | Mouse and keyboard | Controller |
|---|---|---|
| Aim the nose | mouse | right stick |
| Throttle | W / S (mouse wheel sets the lever) | left stick up, down |
| Strafe | A / D | left stick left, right |
| Up, down | Space / C | press left stick |
| Roll | Q / E | LB / RB |
| Fire | left button | RT |
| Boost | Left Shift | A |
| Brake | Left Ctrl | LT (SIM-LITE and ARCADE) |
| Drift | F | LT (DOGFIGHT) |
| Flip (DOGFIGHT) | R | B |
| Flight assist on, off (SIM-LITE) | X | X |
| Look round without turning | Left Alt | press right stick |
| Camera | V | Y |
| Flight style | 1, 2, 3 | D-pad left, right |
| What to do | N | D-pad down |
| Show the keys | H | Start |
| Stand up | hold Backslash | hold Back |

Every key can be changed under Options, Controls, **Voidcraft Fighter Arena**.

## Styles

| | ARCADE | SIM-LITE | DOGFIGHT |
|---|---|---|---|
| Feel | goes where she points | slides; momentum matters | boost, drift turns, flips |
| Speed, with boost | 95, 160 m/s | 90, 140 m/s | 110, 190 m/s |
| Best turn | 150 deg/s at 45 m/s | 88 deg/s at 40 m/s | 118 deg/s at 55 m/s |
| Turn at full speed | 75% | 60% | 52% |
| Guns bear off the nose | 14 deg | 4 deg | 7 deg |
| Throttle | springs back to cruise | lever | lever |
| Only here | levels herself | assist off: coast while the nose turns free | half-second flip for 30 boost |

## Cameras

V steps through CHASE, WIDE CHASE, COCKPIT and NOSE. All of them look exactly where the crosshair aims. Speed widens the
view, boost shakes it, and a chase camera hangs back as she gains speed. Lag and shake move the camera and never turn it,
so they cost no accuracy.

## Fighting

- Brackets mark each drone and how far it is. The ring beside one is where to shoot: put the crosshair on it.
- The green tick on the left arc is the speed she turns best at.
- Boost is the right arc. Empty, it locks until 30%. A kill or a ring gives 25% back, and a kill mends some hull.
- On a controller the aim is carried part of the way a nearby mark moves. The mouse gets no help.
- Hold the trigger and the guns overheat.
- N steps through rings with slow targets, a rookie, a veteran, an ace, and waves.

## What is not there

One pilot at a time. The drones and shots are seen by the pilot only. Her real weapons, power and blocks take no part
and are not damaged. Nothing is saved.

## Checks

`FighterCraftTest`, `FighterCodecTest`, `FighterArenaTest` (skill decides), `HullTrackerTest`, `FighterViewTest` and
`HalcyonFighterScenarioTest` run on every build.
[`verification/halcyon-fighter-arena/`](../verification/halcyon-fighter-arena/README.md) flies and films the real game.
`-Dvoidcraft.bridgeDiagnostics=true` logs every 100 ticks how closely the hull kept to her flight (`FIGHTER tick=`).
