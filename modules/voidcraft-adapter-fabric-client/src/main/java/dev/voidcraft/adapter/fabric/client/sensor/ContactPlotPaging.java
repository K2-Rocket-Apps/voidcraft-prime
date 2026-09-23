package dev.voidcraft.adapter.fabric.client.sensor;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/**
 * Which page of the tactical plot's legend this player is reading, and the key that turns it.
 *
 * <p>Issue #164: when there are more contacts than fit on one page, the legend splits into pages,
 * so every contact's words can be reached. The legend's page line names the key through a key-bind
 * component, which the game renders as whatever the player has bound it to. The HUD and the
 * Tactical console's plot view read the same page, and the console's own button turns it too.
 */
public final class ContactPlotPaging {

    /** The key's name in the controls screen. */
    public static final String KEY_NAME = "key.voidcraft.plot_page";

    /** The controls-screen category every Voidcraft key sits in. */
    public static final String CATEGORY = "key.categories.voidcraft";

    /**
     * What the legend's page line says to press: the bound key's own name, rendered live, so a
     * rebinding shows at once and the component itself never changes.
     */
    public static final Component HINT = Component.keybind(KEY_NAME);

    private static int page;

    /** The registered key, once {@link #registerAll} has run. */
    private static KeyMapping key;

    private ContactPlotPaging() {
    }

    /**
     * Registers the key, defaulting to the right bracket, which vanilla binds to nothing. Called once
     * at client start.
     */
    public static void registerAll() {
        key = KeyBindingHelper.registerKeyBinding(
                new KeyMapping(KEY_NAME, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_BRACKET, CATEGORY));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (key.consumeClick()) {
                next();
            }
        });
        // A new connection starts on the first page rather than wherever the last one was left.
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> page = 0));
    }

    /**
     * Whether a key press is this key. The game only turns key presses into key-mapping clicks while no
     * screen is open, so a screen that shows the plot (the Tactical console) asks this itself.
     *
     * @param keyCode the pressed key
     * @param scanCode its scan code
     * @return true when the press is the bound page key
     */
    public static boolean matches(int keyCode, int scanCode) {
        return key != null && key.matches(keyCode, scanCode);
    }

    /**
     * The page to show; the panel takes it modulo its own page count, so it never needs clamping.
     *
     * @return the page counter
     */
    public static int page() {
        return page;
    }

    /** Turns to the next page. */
    public static void next() {
        page = page == Integer.MAX_VALUE ? 0 : page + 1;
    }
}
