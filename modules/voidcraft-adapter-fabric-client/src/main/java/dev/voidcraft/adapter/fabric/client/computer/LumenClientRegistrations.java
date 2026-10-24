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
 * {@code G} opens Lumen from the deck or over any console, {@code I} is push-to-talk. Both can be rebound. The wake
 * word (Issue #522) is ticked here too, just before push-to-talk.
 */
public final class LumenClientRegistrations {

    /** The key category. */
    public static final String CATEGORY = "key.categories.voidcraft.lumen";

    /**
     * Push-to-talk's default key. It was {@code B} until Issue #526, which a seated pilot's fire-group key also has by
     * default ({@code key.voidcraft.seat.fire_group}), and Minecraft gives one key to one mapping. {@code I} is free in
     * vanilla 1.20.1 and in every other Voidcraft default ({@code VoidcraftKeyDefaultsTest}).
     */
    static final int TALK_DEFAULT_KEY = GLFW.GLFW_KEY_I;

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
        // ADR-0136 D10, D11: the player's machine's runtimes, all outside the game's JVM. The key vault is the
        // operating system's credential store when it has one; the local runtime and voice start nothing until the
        // player approves a download and starts them.
        java.nio.file.Path gameDir = net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir();
        dev.voidcraft.client.lumen.SystemProcessRunner runner = new dev.voidcraft.client.lumen.SystemProcessRunner();
        dev.voidcraft.client.lumen.services.LocalRuntimeService local =
                new dev.voidcraft.client.lumen.services.LocalRuntimeService(gameDir, runner,
                        dev.voidcraft.client.lumen.runtime.HttpTransport.system());
        java.util.Optional<dev.voidcraft.client.lumen.services.LocalVoice> voice = local.voicePaths()
                .map(paths -> new dev.voidcraft.client.lumen.services.LocalVoice(paths, runner));
        LumenClient.get().useServices(new dev.voidcraft.client.lumen.services.OsKeyVault(
                        dev.voidcraft.client.lumen.secret.CredentialStores.forThisMachine(runner,
                                local.layout().root())),
                local, voice.orElse(null));
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            local.shutdown();
            voice.ifPresent(dev.voidcraft.client.lumen.services.LocalVoice::shutdown);
        });
        // ADR-0136 D12: Lumen raises, aloud if the player wants, the alert cue the HUD's own board raises: at most one
        // per rise in severity, only for the ship the player is aboard, and only while the ship's computer works.
        dev.voidcraft.adapter.fabric.client.alert.ShipAlertClientState.setCueSink((cue, kind) ->
                LumenClient.get().controller().ifPresent(lumen -> lumen.alert(alertWords(kind),
                        LumenClient.get().view().availability().operational())));
        MenuScreens.register(BridgeRegistrations.computerStationMenuType(), ComputerStationScreen::new);
        open = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.voidcraft.lumen", InputConstants.Type.KEYSYM,
                GLFW.GLFW_KEY_G, CATEGORY));
        talk = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.voidcraft.lumen_talk",
                InputConstants.Type.KEYSYM, TALK_DEFAULT_KEY, CATEGORY));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            LumenClient.get().tick();
            while (open.consumeClick()) {
                LumenScreens.openOverlay();
            }
            boolean held = talk.isDown() || PushToTalk.get().heldInScreen();
            // Issue #522: the wake word lets the microphone go before push-to-talk takes it.
            WakeWordClient.get().tick(held || PushToTalk.get().busy());
            PushToTalk.get().tick(held);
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
