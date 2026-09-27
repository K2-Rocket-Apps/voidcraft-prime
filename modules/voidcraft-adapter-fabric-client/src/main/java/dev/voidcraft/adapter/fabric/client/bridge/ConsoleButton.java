package dev.voidcraft.adapter.fabric.client.bridge;

import java.util.Objects;
import java.util.function.Supplier;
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
 * <p>Only activation is refused. The key still takes focus, so Tab and the arrow keys move through the
 * console as before, and a key it does not handle — {@code E}, {@code Esc} — still reaches the screen.
 */
public final class ConsoleButton extends Button {

    private ConsoleButton(int x, int y, int width, int height, Component label, OnPress onPress) {
        super(x, y, width, height, label, onPress, Supplier::get);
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

    /** Builds a {@link ConsoleButton}, as {@link Button.Builder} builds a plain one. */
    public static final class Builder {
        private final Component label;
        private final OnPress onPress;
        private Tooltip tooltip;
        private int x;
        private int y;
        private int width = Button.DEFAULT_WIDTH;
        private int height = Button.DEFAULT_HEIGHT;

        private Builder(Component label, OnPress onPress) {
            this.label = Objects.requireNonNull(label, "label");
            this.onPress = Objects.requireNonNull(onPress, "onPress");
        }

        /**
         * @param left the key's left edge, screen pixels
         * @param top the key's top edge, screen pixels
         * @param keyWidth the key's width
         * @param keyHeight the key's height
         * @return this builder
         */
        public Builder bounds(int left, int top, int keyWidth, int keyHeight) {
            this.x = left;
            this.y = top;
            this.width = keyWidth;
            this.height = keyHeight;
            return this;
        }

        /**
         * @param hover the key's tooltip
         * @return this builder
         */
        public Builder tooltip(Tooltip hover) {
            this.tooltip = hover;
            return this;
        }

        /** @return the key */
        public ConsoleButton build() {
            ConsoleButton button = new ConsoleButton(x, y, width, height, label, onPress);
            button.setTooltip(tooltip);
            return button;
        }
    }
}
