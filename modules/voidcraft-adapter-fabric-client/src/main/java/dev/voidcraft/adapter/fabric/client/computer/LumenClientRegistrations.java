package dev.voidcraft.adapter.fabric.client.computer;

import com.mojang.blaze3d.platform.InputConstants;
import dev.voidcraft.adapter.fabric.bridge.BridgeRegistrations;
import dev.voidcraft.adapter.fabric.client.bridge.ConsoleScreens;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.MenuScreens;
import org.lwjgl.glfw.GLFW;

/**
 * The ship computer's client half (ADR-0136 D7, D8, D11): its channel, the Computer Station's screen, and two keys:
 * {@code G} opens Lumen from the deck or over any console, {@code B} is push-to-talk. Both can be rebound.
 */
public final class LumenClientRegistrations {

    /** The key category. */
    public static final String CATEGORY = "key.categories.voidcraft.lumen";

    private static KeyMapping open;
    private static KeyMapping talk;

    private LumenClientRegistrations() {
    }

    /** @return an alert kind as a short spoken line, such as "Hull breach." */
    static String alertWords(dev.voidcraft.model.alert.ShipAlertKind kind) {
        String words = kind.name().replace('_', ' ').toLowerCase(java.util.Locale.ROOT);
        return Character.toUpperCase(words.charAt(0)) + words.substring(1) + ".";
    }

    /** Registers everything once, when the client starts. */
    public static void registerAll() {
        LumenClientNetworking.registerAll();
        // ADR-0136 D12: Lumen raises, aloud if the player wants, the alert cue the HUD's own board raises: at most one
        // per rise in severity, only for the ship the player is aboard, and only while the ship's computer works.
        dev.voidcraft.adapter.fabric.client.alert.ShipAlertClientState.setCueSink((cue, kind) ->
                LumenClient.get().controller().ifPresent(lumen -> lumen.alert(alertWords(kind),
                        LumenClient.get().view().availability().operational())));
        MenuScreens.register(BridgeRegistrations.computerStationMenuType(), ComputerStationScreen::new);
        open = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.voidcraft.lumen", InputConstants.Type.KEYSYM,
                GLFW.GLFW_KEY_G, CATEGORY));
        talk = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.voidcraft.lumen_talk",
                InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_B, CATEGORY));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            LumenClient.get().tick();
            while (open.consumeClick()) {
                LumenScreens.openOverlay();
            }
            PushToTalk.get().tick(talk.isDown() || PushToTalk.get().heldInScreen());
        });
        // Over a console the game's own key handling is the console screen's, so the open key is watched there too.
        ScreenEvents.AFTER_INIT.register((client, screen, scaledWidth, scaledHeight) -> {
            if (!ConsoleScreens.isConsole(screen) || screen instanceof ComputerStationScreen) {
                return;
            }
            ScreenKeyboardEvents.afterKeyPress(screen).register((current, key, scancode, modifiers) -> {
                if (current.getFocused() instanceof EditBox) {
                    return;
                }
                if (open.matches(key, scancode)) {
                    LumenScreens.openOverlay();
                } else if (talk.matches(key, scancode)) {
                    PushToTalk.get().holdInScreen(true);
                }
            });
            ScreenKeyboardEvents.afterKeyRelease(screen).register((current, key, scancode, modifiers) -> {
                if (talk.matches(key, scancode)) {
                    PushToTalk.get().holdInScreen(false);
                }
            });
            ScreenEvents.remove(screen).register(removed -> PushToTalk.get().holdInScreen(false));
        });
    }
}
