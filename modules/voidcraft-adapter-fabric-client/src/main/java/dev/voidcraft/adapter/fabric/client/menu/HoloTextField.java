package dev.voidcraft.adapter.fabric.client.menu;

import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

/**
 * A text field drawn as the consoles' dark glass with a lit frame, which brightens while it has the keyboard, in place
 * of vanilla's black box with a white border. Everything else, typing, selection and the hint, is vanilla's
 * {@link EditBox}: the field is unbordered and its text drawn inset by the frame's padding.
 */
public class HoloTextField extends EditBox {

    /** The pixels between the frame and the text. */
    private static final int PAD = 4;

    private int accentRgb = HoloChrome.CYAN;

    /**
     * @param font the font
     * @param x left
     * @param y top
     * @param width width
     * @param height height
     * @param label what it is, for narration
     */
    public HoloTextField(Font font, int x, int y, int width, int height, Component label) {
        super(font, x, y, width, height, label);
        setBordered(false);
        setTextColor(0xFFEAF6FF);
    }

    /**
     * @param rgb the frame's hue, {@code 0xRRGGBB}
     * @return this field
     */
    public HoloTextField accent(int rgb) {
        this.accentRgb = rgb & 0xFFFFFF;
        return this;
    }

    @Override
    public int getInnerWidth() {
        return Math.max(1, width - 2 * PAD);
    }

    @Override
    public void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        if (!isVisible()) {
            return;
        }
        boolean lit = isFocused();
        int x = getX();
        int y = getY();
        graphics.fill(x, y, x + width, y + height, HoloChrome.argb(0xD8, 0x020A12));
        graphics.fillGradient(x + 1, y + 1, x + width - 1, y + height - 1, HoloChrome.argb(lit ? 0x26 : 0x12,
                accentRgb), HoloChrome.argb(0x04, accentRgb));
        int frame = lit ? HoloChrome.argb(0xFF, HoloChrome.hot(accentRgb, 0.35))
                : HoloChrome.argb(isHovered() ? 0xB0 : 0x78, accentRgb);
        HoloChrome.outline(graphics, x, y, width, height, 2, frame);
        if (lit) {
            graphics.fill(x + 2, y + height - 2, x + width - 2, y + height - 1, HoloChrome.argb(0xA0, accentRgb));
        }
        graphics.pose().pushPose();
        graphics.pose().translate(PAD, (height - 8) / 2.0f, 0.0f);
        super.renderWidget(graphics, mouseX - PAD, mouseY, partialTick);
        graphics.pose().popPose();
    }

    @Override
    public void onClick(double mouseX, double mouseY) {
        super.onClick(mouseX - PAD, mouseY);
    }
}
