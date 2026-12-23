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
replace('creating a superflat world', 'opening the seeded terrain comparison world')
replace('createFreshLevel("planet-ascent"', 'createFreshLevel("terrain-lod-flight"')
replace('WorldPresets.FLAT', 'WorldPresets.NORMAL')
replace('command(client, "time set noon");',
        'command(client, "time set noon");\n        command(client, "gamerule doWeatherCycle false");')
replace('command(client, "tp @s 0 -60 0 0 0");', 'command(client, "tp @s 0 128 0 0 0");')
replace('command(client, "voidcraftdev ship spawn endeavour 0 -60 30");',
        'command(client, "voidcraftdev ship spawn endeavour 0 128 30");')
replace("case WATCH, DONE -> { }", "case WATCH -> { }\n            case DONE -> { if (TerrainFlightProbe.finish(client)) client.stop(); }")
replace('        client.createWorldOpenFlows().createFreshLevel("terrain-lod-flight",',
        """        if ("1".equals(System.getenv("TERRAIN_REOPEN"))) {
            client.createWorldOpenFlows().loadLevel(client.screen, "terrain-lod-flight");
            phase = Phase.JOIN;
            waitTicks = 40;
            return;
        }
        client.createWorldOpenFlows().createFreshLevel("terrain-lod-flight",""")
replace('    private static void join(Minecraft client) {',
        """    private static void join(Minecraft client) {
        if ("1".equals(System.getenv("TERRAIN_REOPEN"))
                && client.screen instanceof net.minecraft.client.gui.screens.BackupConfirmScreen confirm) {
            for (var child : confirm.children()) {
                if (child instanceof net.minecraft.client.gui.components.Button button
                        && button.getMessage().getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents content
                        && content.getKey().equals("selectWorld.backupJoinSkipButton")) {
                    button.onPress();
                    return;
                }
            }
        }""")
replace('        command(client, "tp @s 0 128 0 0 0");',
        """        command(client, "gamemode creative");
        command(client, "tp @s 0 128 0 0 0");""")
replace('        add("up", 20, () -> pressKey(client, "voidcraft.helm.up"));',
        """        if ("1".equals(System.getenv("TERRAIN_EDIT"))) {
            add("surface-edit", 100, () -> command(client,
                    "fill 64 106 48 95 106 79 minecraft:snow_block"));
        }
        int settle = Integer.parseInt(System.getenv().getOrDefault("TERRAIN_SETTLE_SECONDS", "0"));
        if (settle > 0) {
            add("settle-terrain", settle * 20, () -> LOGGER.info("{} waiting for distant terrain", TAG));
        }
        if ("1".equals(System.getenv("TERRAIN_ROUTE"))) {
            add("stationary", 120, () -> TerrainFlightProbe.stationary(client));
        }
        add("up", 20, () -> {
            TerrainFlightProbe.takeoff();
            pressKey(client, "voidcraft.helm.up");
        });""")
replace('        if (spaceTicks == 1 || spaceTicks == 300) {',
        '''        if (p.y < 130 && bridge.isPresent() && watchTicks % 100 == 0) {
            // The assembly can finish before a busy integrated server grants the console lease.
            // Retry the player's interaction rather than starting the measurement on the pad.
            if (client.screen instanceof HelmConsoleScreen screen
                    && client.player.containerMenu instanceof HelmConsoleMenu menu) {
                if (menu.status(BridgeStationBlockEntity.HELM_IDX_TOKEN_HELD) == 0) {
                    client.player.closeContainer();
                } else if (HelmFlightView.on()) {
                    screen.keyPressed(GLFW.GLFW_KEY_SPACE, 0, 0);
                    screen.keyReleased(GLFW.GLFW_KEY_SPACE, 0, 0);
                } else {
                    pressKey(client, "voidcraft.helm.up");
                    screen.keyPressed(GLFW.GLFW_KEY_V, 0, 0);
                    screen.keyReleased(GLFW.GLFW_KEY_V, 0, 0);
                }
            } else {
                use(client, HELM, Direction.NORTH);
            }
        }
        if (TerrainFlightProbe.observe(client, bridge.isPresent())) {
            grab(client, "terrain-flight-final");
            LOGGER.info("{} DONE terrain flight", TAG);
            waitTicks = 15;
            phase = Phase.DONE;
        }
        if (spaceTicks == 1 || spaceTicks == 300) {''')
args.destination.write_text(source)
