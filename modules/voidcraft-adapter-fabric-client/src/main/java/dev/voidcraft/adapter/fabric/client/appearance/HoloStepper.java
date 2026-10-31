package dev.voidcraft.adapter.fabric.client.appearance;

import dev.voidcraft.adapter.fabric.client.bridge.ConsoleChrome;
import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import java.util.function.IntConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * A labelled number with a minus and a plus key, in the consoles' holographic look. A click steps by one, a click
 * with Shift by ten; the mouse wheel over it steps too.
 */
final class HoloStepper extends AbstractWidget {

    private static final int KEY = 11;

    private final Component label;
    private final int min;
    private final int max;
    private final IntConsumer onChange;
    private final int labelWidth;
    private int value;
    private Component zeroText;

    HoloStepper(int x, int y, int width, int height, Component label, int labelWidth, int min, int max, int value,
            IntConsumer onChange) {
        super(x, y, width, height, label);
        this.label = label;
        this.labelWidth = labelWidth;
        this.min = min;
        this.max = max;
        this.value = Math.max(min, Math.min(max, value));
        this.onChange = onChange;
    }

    /**
     * @param text what to show in place of 0
     * @return this stepper
     */
    HoloStepper zeroText(Component text) {
        this.zeroText = text;
        return this;
    }

    int value() {
        return value;
    }

    void setValue(int newValue) {
        int clamped = Math.max(min, Math.min(max, newValue));
        if (clamped != value) {
            value = clamped;
            onChange.accept(value);
        }
    }

    private int step() {
        return Screen.hasShiftDown() ? 10 : 1;
    }

    private int minusX() {
        return getX() + labelWidth;
    }

    private int plusX() {
        return getX() + getWidth() - KEY;
    }

    @Override
    public void onClick(double mouseX, double mouseY) {
        if (mouseX >= minusX() && mouseX < minusX() + KEY) {
            setValue(value - step());
        } else if (mouseX >= plusX()) {
            setValue(value + step());
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (!isMouseOver(mouseX, mouseY)) {
            return false;
        }
        setValue(value + (delta > 0 ? step() : -step()));
        return true;
    }

    @Override
    protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        Font font = Minecraft.getInstance().font;
        int textY = getY() + (getHeight() - 8) / 2;
        graphics.drawString(font, ConsoleChrome.fit(font, label, labelWidth - 2), getX(), textY, 0xFF9FDCEB, false);
        boolean overMinus = isHovered() && mouseX >= minusX() && mouseX < minusX() + KEY;
        boolean overPlus = isHovered() && mouseX >= plusX();
        HoloChrome.key(graphics, font, minusX(), getY(), KEY, getHeight(), Component.literal("-"),
                active && value > min, overMinus, HoloChrome.CYAN);
        HoloChrome.key(graphics, font, plusX(), getY(), KEY, getHeight(), Component.literal("+"),
                active && value < max, overPlus, HoloChrome.CYAN);
        Component shown = value == 0 && zeroText != null ? zeroText : Component.literal(Integer.toString(value));
        int middle = (minusX() + KEY + plusX()) / 2;
        graphics.drawString(font, shown, middle - font.width(shown) / 2, textY, 0xFFEAF6FF, false);
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput output) {
        output.add(NarratedElementType.TITLE, Component.translatable("voidcraft.appearance.narrate.stepper", label,
                value));
    }
}
