package dev.voidcraft.adapter.fabric.client.menu;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.controls.KeyBindsScreen;
import net.minecraft.network.chat.Component;

/**
 * Voidcraft's key bindings, by category, each with the key it is bound to now, and a key that opens Minecraft's own
 * Key Binds screen to change them. Read from the game's options, so it lists every Voidcraft key whatever registered
 * it, and shows a rebinding as soon as the player comes back.
 */
final class ControlsPage implements MenuPage {

    /** What every Voidcraft key category's translation key begins with. */
    private static final String CATEGORY = "key.categories.voidcraft";

    private final VoidcraftMenuScreen screen;

    ControlsPage(VoidcraftMenuScreen screen) {
        this.screen = screen;
    }

    @Override
    public void build(MenuForm form) {
        form.heading(Component.translatable("screen.voidcraft.menu.controls.title"),
                Component.translatable("screen.voidcraft.menu.controls.subtitle"));
        form.wide(box -> MenuPage.key(box, Component.translatable("screen.voidcraft.menu.controls.open"),
                Component.translatable("screen.voidcraft.menu.controls.open.hint"), 0x38E1FF,
                button -> Minecraft.getInstance().setScreen(new KeyBindsScreen(screen,
                        Minecraft.getInstance().options))));
        form.wide(box -> MenuPage.key(box, Component.translatable("key.voidcraft.controller"),
                Component.translatable("voidcraft.controller.setup"), 0x38E1FF, button -> Minecraft.getInstance()
                        .setScreen(new dev.voidcraft.adapter.fabric.client.gamepad.Settings(screen))));
        Map<String, List<KeyMapping>> categories = new LinkedHashMap<>();
        for (KeyMapping mapping : Minecraft.getInstance().options.keyMappings) {
            if (mapping.getCategory().startsWith(CATEGORY)) {
                categories.computeIfAbsent(mapping.getCategory(), category -> new ArrayList<>()).add(mapping);
            }
        }
        for (Map.Entry<String, List<KeyMapping>> category : categories.entrySet()) {
            form.card(Component.translatable(category.getKey()), () -> {
                for (KeyMapping mapping : category.getValue()) {
                    form.keyCap(Component.translatable(mapping.getName()), () -> bound(mapping),
                            () -> mapping.isUnbound() ? MenuForm.WARN : 0xFF7FE6FF);
                }
                form.gap(2);
            });
        }
    }

    private static Component bound(KeyMapping mapping) {
        return mapping.isUnbound() ? Component.translatable("screen.voidcraft.menu.controls.unbound")
                : mapping.getTranslatedKeyMessage();
    }

    /**
     * @param name a key mapping's name, such as {@code key.voidcraft.lumen_talk}
     * @return the key it is bound to now, in words
     */
    static Component boundTo(String name) {
        for (KeyMapping mapping : Minecraft.getInstance().options.keyMappings) {
            if (mapping.getName().equals(name)) {
                return bound(mapping);
            }
        }
        return Component.translatable("screen.voidcraft.menu.controls.unbound");
    }
}
