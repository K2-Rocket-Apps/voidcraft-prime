package dev.voidcraft.adapter.fabric.client.gamepad;

import java.util.function.DoubleConsumer;
import java.util.function.DoubleSupplier;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/** A row with a number that is pushed up and down with the right stick, or drawn with the cursor. */
final class PadSlider extends AbstractSliderButton {
    private final Component name;
    private final Supplier<Component> words;
    private final DoubleConsumer set;
    private final double step;

    /**
     * @param part where it stands now, 0 to 1
     * @param set takes where it was put
     * @param step how far one push moves it
     */
    PadSlider(int x, int y, int w, int h, Component name, Supplier<Component> words, DoubleSupplier part,
            DoubleConsumer set, double step) {
        super(x, y, w, h, name, Math.max(0, Math.min(1, part.getAsDouble())));
        this.name = name;
        this.words = words;
        this.set = set;
        this.step = step;
    }

    @Override
    public void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        boolean on = isHoveredOrFocused();
        int x = getX();
        int y = getY();
        g.fill(x, y, x + width, y + height, on ? 0xB0134B61 : 0x80092636);
        g.fill(x, y, x + 2, y + height, on ? PadArt.ACCENT : 0xFF1D5A6E);
        int from = x + 7;
        int to = x + width - 7;
        int at = (int) (from + (to - from) * value);
        g.fill(from, y + height - 5, to, y + height - 3, 0xFF0B3040);
        g.fill(from, y + height - 5, at, y + height - 3, PadArt.ACCENT);
        g.fill(at - 1, y + height - 7, at + 2, y + height - 1, 0xFFFFFFFF);
        var font = Minecraft.getInstance().font;
        int color = on ? 0xFFFFFFFF : PadArt.SOFT;
        PadArt.fitted(g, font, name, x + 7, y + 3, width * .66, -1, color);
        PadArt.fitted(g, font, words.get(), x + width - 6, y + 3, width * .3, 1, PadArt.GOLD);
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (key != GLFW.GLFW_KEY_LEFT && key != GLFW.GLFW_KEY_RIGHT) {
            return false;
        }
        value = Math.max(0, Math.min(1, value + (key == GLFW.GLFW_KEY_LEFT ? -step : step)));
        applyValue();
        return true;
    }

    @Override
    protected void updateMessage() {
        setMessage(Component.translatable("voidcraft.pad.slider", name, words.get()));
    }

    @Override
    protected void applyValue() {
        set.accept(value);
        updateMessage();
    }
}
