package dev.voidcraft.adapter.fabric.client.bridge;

import java.util.Objects;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

/**
 * A console key drawn as light ({@link HoloChrome#key}) rather than vanilla's stone button: everything a
 * vanilla {@link Button} does, keyboard included, in the consoles' holographic look. {@link ConsoleButton}
 * is the same key closed to Space and Enter, for keys that send a command to the ship.
 */
public class HoloButton extends Button {

    private int accentRgb = HoloChrome.CYAN;
    private boolean selected;

    /**
     * @param x left
     * @param y top
     * @param width width
     * @param height height
     * @param label the key's label
     * @param onPress what a press does
     */
    protected HoloButton(int x, int y, int width, int height, Component label, OnPress onPress) {
        super(x, y, width, height, label, onPress, Supplier::get);
    }

    /**
     * Starts a key.
     *
     * @param label the key's label
     * @param onPress what a press does
     * @return the builder
     */
    public static Builder holo(Component label, OnPress onPress) {
        return new Builder(label, onPress, false);
    }

    /**
     * @param rgb the key's hue, {@code 0xRRGGBB}
     * @return this key
     */
    public HoloButton accent(int rgb) {
        this.accentRgb = rgb & 0xFFFFFF;
        return this;
    }

    /**
     * Marks the key as the one chosen of its row, a tab whose page is showing: it is drawn lit, as a hovered
     * key is, with a bar of light under it.
     *
     * @param chosen whether it is the chosen one
     * @return this key
     */
    public HoloButton selected(boolean chosen) {
        this.selected = chosen;
        return this;
    }

    @Override
    protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        HoloChrome.key(graphics, Minecraft.getInstance().font, getX(), getY(), getWidth(), getHeight(), getMessage(),
                active, isHoveredOrFocused() || selected, accentRgb);
        if (selected) {
            graphics.fill(getX() + 2, getY() + getHeight() + 1, getX() + getWidth() - 2, getY() + getHeight() + 2,
                    HoloChrome.argb(0xFF, HoloChrome.hot(accentRgb, 0.5)));
        }
    }

    /** Builds a {@link HoloButton}, or a {@link ConsoleButton}, as {@link Button.Builder} builds a plain one. */
    public static class Builder {
        private final Component label;
        private final OnPress onPress;
        private final boolean command;
        private Tooltip tooltip;
        private int x;
        private int y;
        private int width = Button.DEFAULT_WIDTH;
        private int height = Button.DEFAULT_HEIGHT;
        private int accent = HoloChrome.CYAN;

        Builder(Component label, OnPress onPress, boolean command) {
            this.label = Objects.requireNonNull(label, "label");
            this.onPress = Objects.requireNonNull(onPress, "onPress");
            this.command = command;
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

        /**
         * @param rgb the key's hue, {@code 0xRRGGBB}
         * @return this builder
         */
        public Builder accent(int rgb) {
            this.accent = rgb & 0xFFFFFF;
            return this;
        }

        /** @return the key */
        public HoloButton build() {
            HoloButton button = command
                    ? new ConsoleButton(x, y, width, height, label, onPress)
                    : new HoloButton(x, y, width, height, label, onPress);
            button.setTooltip(tooltip);
            button.accent(accent);
            return button;
        }
    }
}
