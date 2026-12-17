"""Adapt the existing Endeavour harness in a disposable Gradle source copy."""
import argparse
from pathlib import Path

parser = argparse.ArgumentParser()
parser.add_argument("upstream", type=Path)
parser.add_argument("destination", type=Path)
args = parser.parse_args()
source = args.upstream.read_text()


def replace(old, new):
    global source
    if source.count(old) != 1:
        raise ValueError(f"Endeavour harness changed at {old!r}")
    source = source.replace(old, new)


replace('LOGGER.info("{} harness installed mode={}", TAG, MODE);',
        'LOGGER.info("{} harness installed mode={}", TAG, MODE);\n        TerrainFlightProbe.register();')
replace('1280, 720);', '960, 540);\n        GLFW.glfwSetWindowPos(client.getWindow().getWindow(), 0, 0);')
replace('creating a superflat world', 'creating the seeded terrain comparison world')
replace('createFreshLevel("planet-ascent"', 'createFreshLevel("terrain-lod-flight"')
replace('WorldPresets.FLAT', 'WorldPresets.NORMAL')
replace('command(client, "time set noon");',
        'command(client, "time set noon");\n        command(client, "gamerule doWeatherCycle false");')
replace('command(client, "tp @s 0 -60 0 0 0");', 'command(client, "tp @s 0 128 0 0 0");')
replace('command(client, "voidcraftdev ship spawn endeavour 0 -60 30");',
        'command(client, "voidcraftdev ship spawn endeavour 0 128 30");')
replace("case WATCH, DONE -> { }", "case WATCH -> { }\n            case DONE -> client.stop();")
replace('        if (spaceTicks == 1 || spaceTicks == 300) {',
        '''        if (TerrainFlightProbe.observe(client, bridge.isPresent())) {
            grab(client, "terrain-flight-final");
            LOGGER.info("{} DONE terrain flight", TAG);
            waitTicks = 15;
            phase = Phase.DONE;
        }
        if (spaceTicks == 1 || spaceTicks == 300) {''')
args.destination.write_text(source)
