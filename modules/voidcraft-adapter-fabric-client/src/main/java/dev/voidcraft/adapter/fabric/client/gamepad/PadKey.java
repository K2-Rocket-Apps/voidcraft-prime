package dev.voidcraft.adapter.fabric.client.gamepad;

import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/** One row of the controller's pages: what it is on the left, what it is set to on the right. */
final class PadKey extends AbstractWidget {
    /** The button the controller's picture lights while this row is pointed at, or -1. */
    final int button;
    private final Supplier<Component> value;
    private final Runnable press;
    private final boolean lit;

    PadKey(int x, int y, int w, int h, Component name, Supplier<Component> value, int button, boolean lit,
            Runnable press) {
        super(x, y, w, h, name);
        this.value = value;
        this.button = button;
        this.lit = lit;
        this.press = press;
    }

    @Override
    protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        boolean on = isHoveredOrFocused();
        int x = getX();
        int y = getY();
        g.fill(x, y, x + width, y + height, lit ? 0xC00D6C85 : on ? 0xB0134B61 : 0x80092636);
        g.fill(x, y, x + 2, y + height, lit || on ? PadArt.ACCENT : 0xFF1D5A6E);
        var font = Minecraft.getInstance().font;
        Component right = value.get();
        int color = on || lit ? 0xFFFFFFFF : PadArt.SOFT;
        int room = width - 12;
        if (right == CommonComponents.EMPTY) {
            PadArt.fitted(g, font, getMessage(), x + width / 2.0, y + height / 2.0 - 4, room, 0, color);
            return;
        }
        int wide = Math.min(font.width(right), room / 2);
        PadArt.fitted(g, font, getMessage(), x + 7, y + height / 2.0 - 4, room - wide - 6, -1, color);
        PadArt.fitted(g, font, right, x + width - 6, y + height / 2.0 - 4, room / 2, 1, PadArt.GOLD);
    }

    @Override
    public void onClick(double x, double y) {
        press.run();
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (active && visible && (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_SPACE
                || key == GLFW.GLFW_KEY_KP_ENTER)) {
            playDownSound(Minecraft.getInstance().getSoundManager());
            press.run();
            return true;
        }
        return false;
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput out) {
        out.add(NarratedElementType.TITLE, CommonComponents.joinForNarration(getMessage(), value.get()));
    }
}
