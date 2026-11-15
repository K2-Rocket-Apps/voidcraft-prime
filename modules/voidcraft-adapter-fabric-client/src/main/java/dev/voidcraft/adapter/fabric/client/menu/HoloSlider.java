package dev.voidcraft.adapter.fabric.client.menu;

import dev.voidcraft.adapter.fabric.client.bridge.ConsoleChrome;
import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import java.util.Objects;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleFunction;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.network.chat.Component;

/**
 * A slider drawn as a console key with a lit track and a bright handle, its label the value it sets. Dragging, clicking
 * and the arrow keys are vanilla's {@link AbstractSliderButton}; only the look is the consoles'.
 *
 * <p>The label follows every step, but the value is handed on only once it is let go of ({@link #commit}): when the
 * mouse is released or the arrow key lifted, and by its screen when another control takes the keyboard or the screen
 * is built again or closed ({@link VoidcraftMenuScreen}). A drag across the track is one change, not one a pixel, so
 * whatever saves it writes once. (Vanilla takes the keyboard from a control and gives it back when the control is
 * clicked again, so losing it is the screen's to judge, not the slider's.)
 */
public final class HoloSlider extends AbstractSliderButton {

    private final DoubleFunction<Component> label;
    private final DoubleConsumer onChange;
    private int accentRgb = HoloChrome.CYAN;
    private boolean pending;

    /**
     * @param x left
     * @param y top
     * @param width width
     * @param height height
     * @param initial where it starts, 0 to 1
     * @param label the label for a position, 0 to 1
     * @param onChange told the new position, 0 to 1, once it is let go of
     */
    public HoloSlider(int x, int y, int width, int height, double initial, DoubleFunction<Component> label,
            DoubleConsumer onChange) {
        super(x, y, width, height, Component.empty(), Math.max(0.0, Math.min(1.0, initial)));
        this.label = Objects.requireNonNull(label, "label");
        this.onChange = Objects.requireNonNull(onChange, "onChange");
        updateMessage();
    }

    /**
     * @param rgb its hue, {@code 0xRRGGBB}
     * @return this slider
     */
    public HoloSlider accent(int rgb) {
        this.accentRgb = rgb & 0xFFFFFF;
        return this;
    }

    /** @return whether a position has been chosen that has not been handed on yet */
    public boolean pending() {
        return pending;
    }

    /** Hands on the position chosen, if it has not been already. */
    public void commit() {
        if (pending) {
            pending = false;
            onChange.accept(value);
        }
    }

    @Override
    protected void updateMessage() {
        setMessage(label.apply(value));
    }

    @Override
    protected void applyValue() {
        pending = true;
    }

    @Override
    public void onRelease(double mouseX, double mouseY) {
        super.onRelease(mouseX, mouseY);
        commit();
    }

    @Override
    public boolean keyReleased(int keyCode, int scanCode, int modifiers) {
        commit();
        return super.keyReleased(keyCode, scanCode, modifiers);
    }

    @Override
    public void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        Font font = Minecraft.getInstance().font;
        boolean lit = isHoveredOrFocused();
        int x = getX();
        int y = getY();
        HoloChrome.key(graphics, font, x, y, width, height, Component.empty(), active, lit, accentRgb);
        int track = width - 12;
        int filled = (int) Math.round(track * value);
        HoloChrome.bar(graphics, x + 6, y + height - 5, track, 2, filled, HoloChrome.argb(0xFF, accentRgb));
        int handle = x + 6 + filled;
        graphics.fill(handle - 1, y + 2, handle + 2, y + height - 2,
                HoloChrome.argb(0xFF, HoloChrome.hot(accentRgb, lit ? 0.75 : 0.45)));
        Component fitted = ConsoleChrome.fit(font, getMessage(), width - 8);
        graphics.drawString(font, fitted, x + (width - font.width(fitted) + 1) / 2, y + (height - 8) / 2 - 1,
                HoloChrome.argb(0xFF, lit ? 0xFFFFFF : HoloChrome.hot(accentRgb, 0.7)), false);
    }
}
