package dev.voidcraft.adapter.fabric.client.menu;

import dev.voidcraft.adapter.fabric.client.bridge.HoloButton;
import java.util.Objects;
import java.util.function.Consumer;
import net.minecraft.network.chat.Component;

/**
 * An on/off switch drawn as a console key: lit green and reading <i>On</i>, or unlit and reading <i>Off</i>. A press,
 * or Enter or Space while it has the keyboard, flips it and tells its owner.
 */
public final class HoloToggle extends HoloButton {

    private static final int ON = 0x7CE38B;
    private static final int OFF = 0x7F95A3;

    private final Consumer<Boolean> onChange;
    private boolean on;

    /**
     * @param x left
     * @param y top
     * @param width width
     * @param height height
     * @param initial whether it starts on
     * @param onChange told each new state
     */
    public HoloToggle(int x, int y, int width, int height, boolean initial, Consumer<Boolean> onChange) {
        super(x, y, width, height, Component.empty(), button -> ((HoloToggle) button).flip());
        this.onChange = Objects.requireNonNull(onChange, "onChange");
        show(initial);
    }

    /** @return whether it is on */
    public boolean on() {
        return on;
    }

    private void flip() {
        show(!on);
        onChange.accept(on);
    }

    private void show(boolean next) {
        on = next;
        setMessage(Component.translatable(on ? "screen.voidcraft.menu.on" : "screen.voidcraft.menu.off"));
        accent(on ? ON : OFF);
    }
}
