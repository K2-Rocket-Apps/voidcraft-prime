package dev.voidcraft.adapter.fabric.client.bridge;

import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

/**
 * A bridge console key that sends a command to the ship: it answers the mouse only.
 *
 * <p>A vanilla {@link Button} keeps focus after it is clicked, and a focused button presses itself
 * again on Space or Enter. On a console that meant any Space or Enter pressed with the console open
 * re-sent the last command clicked — a second Emergency Stop, a Release of the target just designated,
 * another point-defence or overcharge change — which nobody meant. The Tactical fire and launch keys
 * had already been closed to the keyboard for that reason (a torpedo that seemed to launch on its own);
 * this is the same rule for every server-command key on every bridge console.
 *
 * <p>It is drawn as light, as every console key is ({@link HoloButton}).
 *
 * <p>Only activation is refused. The key still takes focus, so Tab and the arrow keys move through the
 * console as before, and a key it does not handle — {@code E}, {@code Esc} — still reaches the screen.
 */
public final class ConsoleButton extends HoloButton {

    ConsoleButton(int x, int y, int width, int height, Component label, OnPress onPress) {
        super(x, y, width, height, label, onPress);
    }

    /**
     * Starts a console key.
     *
     * @param label the key's label
     * @param onPress what a mouse press does
     * @return the builder
     */
    public static Builder command(Component label, OnPress onPress) {
        return new Builder(label, onPress);
    }

    /** Space and Enter do not press a console key; see the class comment. */
    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        return false;
    }

    /** Builds a {@link ConsoleButton}. */
    public static final class Builder extends HoloButton.Builder {

        private Builder(Component label, OnPress onPress) {
            super(label, onPress, true);
        }

        @Override
        public Builder bounds(int left, int top, int keyWidth, int keyHeight) {
            super.bounds(left, top, keyWidth, keyHeight);
            return this;
        }

        @Override
        public Builder tooltip(Tooltip hover) {
            super.tooltip(hover);
            return this;
        }

        @Override
        public Builder accent(int rgb) {
            super.accent(rgb);
            return this;
        }

        /** @return the key */
        @Override
        public ConsoleButton build() {
            return (ConsoleButton) super.build();
        }
    }
}
