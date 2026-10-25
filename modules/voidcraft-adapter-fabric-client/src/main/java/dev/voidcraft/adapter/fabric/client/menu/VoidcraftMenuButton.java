package dev.voidcraft.adapter.fabric.client.menu;

import dev.voidcraft.adapter.fabric.client.bridge.HoloButton;
import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

/**
 * The <b>Voidcraft</b> key on the title screen and the pause menu: a console key on dark glass, so it reads over the
 * title screen's panorama as well as over the pause menu's dimmed world, with a small lit diamond, the bridge's mark,
 * before its name when the key is wide enough to hold both.
 */
public final class VoidcraftMenuButton extends HoloButton {

    /**
     * @param x left
     * @param y top
     * @param width width
     * @param height height
     * @param onPress opens the menu
     */
    public VoidcraftMenuButton(int x, int y, int width, int height, OnPress onPress) {
        super(x, y, width, height, Component.translatable("screen.voidcraft.menu.button"), onPress);
        setTooltip(Tooltip.create(Component.translatable("screen.voidcraft.menu.button.tooltip")));
    }

    @Override
    protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        int x = getX();
        int y = getY();
        graphics.fill(x, y, x + getWidth(), y + getHeight(), HoloChrome.argb(0xE6, 0x030B14));
        super.renderWidget(graphics, mouseX, mouseY, partialTick);
        int label = Minecraft.getInstance().font.width(getMessage());
        int left = x + (getWidth() - label) / 2 - 10;
        if (left >= x + 5) {
            int cy = y + getHeight() / 2;
            int colour = HoloChrome.argb(0xFF, HoloChrome.hot(HoloChrome.CYAN, isHoveredOrFocused() ? 0.7 : 0.4));
            for (int row = -3; row <= 3; row++) {
                int half = 3 - Math.abs(row);
                graphics.fill(left - half, cy + row, left + half + 1, cy + row + 1, colour);
            }
        }
    }
}
