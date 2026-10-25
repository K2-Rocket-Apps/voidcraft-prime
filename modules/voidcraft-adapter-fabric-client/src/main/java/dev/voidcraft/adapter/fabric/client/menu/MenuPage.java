package dev.voidcraft.adapter.fabric.client.menu;

import dev.voidcraft.adapter.fabric.client.bridge.HoloButton;
import dev.voidcraft.adapter.fabric.client.bridge.HoloDropdown;
import dev.voidcraft.client.menu.Box;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

/**
 * One page of the Voidcraft menu. The menu keeps one of each for as long as it is open and builds the showing one again
 * whenever it changes, so a page keeps what it knows between builds (what a key press said, a key's stored state)
 * and asks the services again for anything that can change behind it.
 */
interface MenuPage {

    /**
     * Lays the page out.
     *
     * @param form the page's column
     */
    void build(MenuForm form);

    /** Folds whatever was typed into the settings, before the page is built again or left. */
    default void keep() {
    }

    /** Once a client tick while the page shows. */
    default void tick() {
    }

    /**
     * @param box where it goes
     * @param label its label
     * @param onPress what a press does
     * @return a key
     */
    static HoloButton key(Box box, Component label, Button.OnPress onPress) {
        return HoloButton.holo(label, onPress).bounds(box.x(), box.y(), box.width(), box.height()).build();
    }

    /**
     * @param box where it goes
     * @param label its label
     * @param hint its tooltip
     * @param accent its hue
     * @param onPress what a press does
     * @return a key with a tooltip
     */
    static HoloButton key(Box box, Component label, Component hint, int accent, Button.OnPress onPress) {
        return HoloButton.holo(label, onPress).bounds(box.x(), box.y(), box.width(), box.height())
                .tooltip(Tooltip.create(hint)).accent(accent).build();
    }

    /**
     * @param box where it goes
     * @param on whether it starts on
     * @param onChange told each new state
     * @return an on/off switch, no wider than it needs to be
     */
    static HoloToggle toggle(Box box, boolean on, Consumer<Boolean> onChange) {
        return new HoloToggle(box.x(), box.y(), Math.min(box.width(), 72), box.height(), on, onChange);
    }

    /**
     * @param box where it goes
     * @param options the choices
     * @param selected the one chosen
     * @param onChange told the index of a new choice
     * @return a dropdown
     */
    static HoloDropdown choice(Box box, List<Component> options, int selected, IntConsumer onChange) {
        return new HoloDropdown(box.x(), box.y(), box.width(), box.height(), options, selected, onChange);
    }

    /**
     * @param font the font
     * @param box where it goes
     * @param max the longest text it takes
     * @param value what it holds at first
     * @param hint what it shows while empty
     * @return a text field
     */
    static HoloTextField field(Font font, Box box, int max, String value, Component hint) {
        HoloTextField field = new HoloTextField(font, box.x(), box.y(), box.width(), box.height(), hint);
        field.setMaxLength(max);
        field.setValue(value);
        field.setHint(hint);
        return field;
    }
}
