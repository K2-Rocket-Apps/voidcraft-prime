# World weather: Earth's weather and sky stay on Earth

The live check for [ADR-0176 Amendment 1](../../docs/decisions/0176-planet-surface-generation-from-real-data.md) and for
the dust rule in [ADR-0126](../../docs/decisions/0126-space-visuals-presentation-and-cube-celestials.md): a dedicated
server started twice on one world, the second time while it rains, and **one real development client** under Xvfb.
The owner saw it snow in space. Several separate causes can look like that, and this check covers each one.

```bash
scripts/world-weather-smoke.sh
```

```bash
WORLD_WEATHER_EVIDENCE=after-sodium-iris WORLD_WEATHER_MODS=<folder of client mod jars> scripts/world-weather-smoke.sh
```

`WeatherMixinRegistrationTest` asks the same rules on every build (`./gradlew registryTest`): it starts Fabric's own
loader and calls Minecraft's own methods with every mixin in them, so a rule nothing uses any more fails there. It draws
nothing and runs no server, which is what this check is for.

`scripts/world-weather-judge.py` prints PASS or FAIL per assertion, and the script exits 0 only when all of them hold.
Logs go to `build/reports/runtime/world-weather/`. `WORLD_WEATHER_EVIDENCE=<tag>` keeps the frames and the verdict in a
folder of that name here. A run takes about 17 minutes. Run no other Gradle work meanwhile.

`WorldWeatherWitness.java.txt` is copied into the client's source for the run and removed at the end, also when the run
is stopped from outside, which stops its server and client too. After a `SIGKILL` nothing is cleaned up: delete
`WorldWeatherWitness.java` from the client package and check out `VoidcraftClientBootstrap.java`.

## Results (2026-12-22 to 2026-12-26: 4 cores, 16 GB, OpenJDK 17, Mesa software rendering)

| Run | What ran | Verdict |
|---|---|---|
| `before` | the red commit b8b0745a6, in a disposable copy (its summary names the copy's own commit) | 8 passed, 27 failed |
| `after` | 7a5288754, the fix merged with develop | 35 passed, 0 failed |
| `after-sodium-iris` | 2bca4a038, the same game code, with Sodium 0.5.13 and Iris 1.7.6 (no shader pack) and a stricter check | 37 passed, 0 failed |
| `after-rain-height` | d3a666a87: rain reaches nothing above the clouds, merged with develop cccf5c932; no Sodium or Iris | 39 passed, 0 failed |

The numbers under "After" are from `after`. The two rows before the last are from `after-sodium-iris`, where everything
above them passed as well. The last row is from `after-rain-height`, where all the others passed again; that folder keeps
no pictures. `summary.txt` in each folder has every number.

| What was looked at | Before | After |
|---|---|---|
| Earth's storm, seen by a client on Luna, in the Nether, in space (rain level, 0 to 1) | 1.0, 0.2, 0.2 | 0, 0, 0 |
| The same storm, seen by a client on Earth | 1.0 | 1.0 |
| Server started while it rains on Earth: does it rain in space, on Luna, on Mars? | yes, yes, yes | no, no, no |
| Snow over Earth at y 250, 300, 350 (part of the picture that moves in a second) | 16% each | 16% each, faint at y 350 |
| The same at y 400, 450, 500 and 5,000 | 16% each | 0 |
| Splashes on a ship's deck at y 250 and y 450 | 637, 0 | 641, 0 |
| Snow layers on a ship's deck in 1,200 ticks at y 200 and at y 700 over snowy land | 72, 68 | 62, 0 |
| Snow layers in space at y 500: a ship's deck, a roof of world blocks | 65, 169 | 0, 0 |
| Snow layers on a roof on Luna and on Mars in 600 ticks | 93, 95 | 0, 0 |
| Clouds and sunrise colours over Luna and Mars | yes | no |
| Earth's moon overhead at midnight on Luna and Mars | yes | no |
| Pixels of dust in a sealed black room, one picture each | 36 in a ship, 92 in world blocks | 0, 0 |
| The same in all four directions, and in open space before a black wall | not counted this way | 0, 0, and 67 in open space |
| How wide the Sun is over Mars, against over Luna | not measured | 0.647 (44 and 68 pixels); 1 / 1.524 is 0.656 |
| Ticks a player still burns after about 4 s in the rain, set alight for 300: above the clouds, and below them | -20 at y 450 | 220 at y 460, -20 at y 260 |

- The space roofs are at y 500 on purpose. Lower down space is too warm for snow, and the check would prove nothing.
- -20 ticks means the rain put the fire out. The -20 above the clouds was measured in a separate run on the game code of
  2bca4a038, 1.2 s after the fire was lit, because the script had no such step yet. Until then rain that nobody saw or
  heard still put out fires above y 400.
- The row of one picture each counts pixels 6 above the picture's middle brightness, taken from the full-size pictures
  of `before` and `after` afterwards. Both runs themselves counted pixels above 30. That was too coarse: dust at rest is
  now drawn at 0.3 of its strength, which is at most 30, so 0 pixels there did not prove the rule for rooms. The check
  has since counted the finer way, and it has to find dust in open space with the same measure.

## Pictures

| | Before | After |
|---|---|---|
| Snow over Earth, at y 500 | ![](before/climb-500.jpg) | ![](after/climb-500.jpg) |
| A ship at y 700 | ![](before/ship-high.jpg) | ![](after/ship-high.jpg) |
| Straight up on Luna at midnight | ![](before/luna-midnight.jpg) | ![](after/luna-midnight.jpg) |

The snow on the second deck fell at y 200, just before the ship was moved up. It is cleared before the count.
The noon pictures of Luna and Mars look the same before and after, as they should: their sky and fog colours were
already right.

| | Over Luna | Over Mars |
|---|---|---|
| The Sun at noon | ![](after-sodium-iris/luna-sun.jpg) | ![](after-sodium-iris/mars-sun.jpg) |

## What it does not show

- The client draws in software, so nothing here is a frame time.
- No shader pack was on. A pack can draw its own rain, clouds, Sun and moon.
- The sky over Earth is still grey while it rains, at every height. Only what falls, and what it does, stops above the
  clouds.
- Only a player is set on fire. Wolves, campfires and tridents ask the game the same question, and
  `WeatherMixinRegistrationTest` checks its answer by height, but none of them is tried here.
- One player visits the worlds in turn. No two players stand in two worlds at the same time.
- Snow that a world saved before the fix stays where it is.
