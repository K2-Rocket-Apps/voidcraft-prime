package dev.voidcraft.adapter.fabric.client.gamepad;

import dev.voidcraft.adapter.fabric.client.warp.WarpInputGate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;

/**
 * What a place on the command wheel can do: press any key mapping of the game, whatever mod it is from and whether or
 * not it is bound, or one of the few things the game reads from the keyboard without a mapping.
 */
final class PadCommands {

    static final String NONE = "";
    private static final String OWN = "pad.";
    private static final List<String> SPECIAL = List.of("pad.wrist", "pad.settings", "pad.drop_stack", "pad.hide_hud",
            "pad.screenshot", "pad.debug");
    /** Keys that are held for as long as they are wanted. The wheel holds them until the next button. */
    private static final List<String> HELD = List.of("key.voidcraft.lumen_talk", "key.playerlist",
            "key.voidcraft.fighter.free_look");

    private static final Map<String, PadIcon> ICONS = Map.ofEntries(
            Map.entry("key.voidcraft.communicator_recall", PadIcon.COMMUNICATOR),
            Map.entry("key.voidcraft.phaser.next_setting", PadIcon.PHASER),
            Map.entry("key.voidcraft.phaser.previous_setting", PadIcon.PHASER),
            Map.entry("key.voidcraft.phaser.settings", PadIcon.SYSTEMS),
            Map.entry("key.voidcraft.phaser.swap_cell", PadIcon.CELL),
            Map.entry("key.voidcraft.sight_body", PadIcon.PLANET),
            Map.entry("key.voidcraft.warp_camera", PadIcon.CAMERA),
            Map.entry("key.voidcraft.hud_density", PadIcon.EYE),
            Map.entry("key.voidcraft.lumen_talk", PadIcon.MICROPHONE),
            Map.entry("key.voidcraft.lumen", PadIcon.LUMEN),
            Map.entry("key.voidcraft.plot_page", PadIcon.PLOT),
            Map.entry("key.voidcraft.helm.flight_view", PadIcon.HELM),
            Map.entry("key.voidcraft.bug_recorder", PadIcon.BUG),
            Map.entry("key.voidcraft.bug_recorder.mark", PadIcon.FLAG),
            Map.entry("key.voidcraft.performance.toggle", PadIcon.GAUGE),
            Map.entry("key.voidcraft.performance.edit", PadIcon.WRENCH),
            Map.entry("key.playerlist", PadIcon.CREW),
            Map.entry("key.socialInteractions", PadIcon.CREW),
            Map.entry("key.advancements", PadIcon.STAR),
            Map.entry("pad.wrist", PadIcon.WRIST),
            Map.entry("pad.settings", PadIcon.CONTROLS),
            Map.entry("pad.drop_stack", PadIcon.DROP),
            Map.entry("pad.hide_hud", PadIcon.EYE),
            Map.entry("pad.screenshot", PadIcon.SHOT),
            Map.entry("pad.debug", PadIcon.GAUGE));

    private PadCommands() {
    }

    /** Everything a place can be given: nothing, the pad's own commands, then every key of the game. */
    static List<String> all(Minecraft client) {
        List<String> names = new ArrayList<>();
        names.add(NONE);
        names.addAll(SPECIAL);
        for (KeyMapping key : client.options.keyMappings) {
            names.add(key.getName());
        }
        return names;
    }

    static Component name(String command) {
        if (command.isEmpty()) {
            return Component.translatable("voidcraft.pad.command.none");
        }
        // The short names of the wheel's own set; any other key goes by the name it has in the game's own list.
        String own = "voidcraft.pad.command." + command.replace("key.voidcraft.", "").replace("key.", "")
                .replace(OWN, "");
        return net.minecraft.client.resources.language.I18n.exists(own) ? Component.translatable(own)
                : Component.translatable(command);
    }

    static PadWheel.Key key(String command) {
        return new PadWheel.Key(command.isEmpty() ? null : ICONS.getOrDefault(command, PadIcon.KEY), name(command));
    }

    private static KeyMapping mapping(Minecraft client, String name) {
        for (KeyMapping key : client.options.keyMappings) {
            if (key.getName().equals(name)) {
                return key;
            }
        }
        return null;
    }

    /** @return the key the wheel goes on holding, or null */
    static KeyMapping run(Minecraft client, String command) {
        switch (command) {
            case NONE -> { }
            case "pad.wrist" -> client.setScreen(new FieldGuide());
            case "pad.settings" -> client.setScreen(new Settings(null));
            case "pad.drop_stack" -> dropStack(client);
            case "pad.hide_hud" -> client.options.hideGui = !client.options.hideGui;
            case "pad.debug" -> client.options.renderDebug = !client.options.renderDebug;
            case "pad.screenshot" -> Screenshot.grab(client.gameDirectory, client.getMainRenderTarget(), message ->
                    client.execute(() -> client.gui.getChat().addMessage(message)));
            default -> {
                KeyMapping key = mapping(client, command);
                if (key != null && HELD.contains(command) && !WarpInputGate.blocks(key)) {
                    return key;
                } else if (key != null) {
                    Gamepad.tap(key);
                }
            }
        }
        return null;
    }

    static void dropStack(Minecraft client) {
        if (client.player != null && !client.player.isSpectator() && client.player.drop(true)) {
            client.player.swing(InteractionHand.MAIN_HAND);
        }
    }
}
