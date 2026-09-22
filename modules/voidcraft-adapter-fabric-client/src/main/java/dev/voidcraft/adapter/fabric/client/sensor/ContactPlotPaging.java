package dev.voidcraft.adapter.fabric.client.sensor;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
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

    private ContactPlotPaging() {
    }

    /**
     * Registers the key, defaulting to the right bracket, which vanilla binds to nothing. Called once
     * at client start.
     */
    public static void registerAll() {
        KeyMapping key = KeyBindingHelper.registerKeyBinding(
                new KeyMapping(KEY_NAME, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_BRACKET, CATEGORY));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (key.consumeClick()) {
                next();
            }
        });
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
