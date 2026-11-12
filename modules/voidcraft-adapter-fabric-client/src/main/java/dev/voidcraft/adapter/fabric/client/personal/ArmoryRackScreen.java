package dev.voidcraft.adapter.fabric.client.personal;

import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.adapter.fabric.personal.ArmoryRackBlockEntity;
import dev.voidcraft.adapter.fabric.personal.ArmoryRackMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * The armory rack's screen (ADR-0149): its six slots on glass, each with the charge bar its item already carries,
 * and a status line the server keeps current: no ship power, idle, or charging at so many watts.
 */
public final class ArmoryRackScreen extends AbstractContainerScreen<ArmoryRackMenu> {

    public ArmoryRackScreen(ArmoryRackMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth = 176;
        imageHeight = 178;
        inventoryLabelY = ArmoryRackMenu.INVENTORY_Y - 11;
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        int x = leftPos;
        int y = topPos;
        HoloChrome.panel(graphics, x, y, imageWidth, imageHeight, HoloChrome.argb(0xFF, 0xFFC23A), true);
        for (Slot slot : menu.slots) {
            int sx = x + slot.x - 1;
            int sy = y + slot.y - 1;
            boolean rack = slot.index < ArmoryRackBlockEntity.SLOTS;
            int colour = rack ? 0x3AFFC23A : 0x2A4FD8FF;
            graphics.fill(sx, sy, sx + 18, sy + 18, 0xC0020A12);
            graphics.fill(sx, sy, sx + 18, sy + 1, colour | 0x60000000);
            graphics.fill(sx, sy + 17, sx + 18, sy + 18, colour | 0x60000000);
            if (rack) {
                ItemStack stack = slot.getItem();
                boolean charging = menu.servedWatts() > 0 && !stack.isEmpty() && stack.getBarWidth() < 13;
                graphics.fill(sx + 7, sy + 19, sx + 11, sy + 21, charging ? 0xFF4FD8FF
                        : stack.isEmpty() ? 0xFF223040 : 0xFF8AE07A);
            }
        }
        Component status;
        int colour;
        if (!menu.onShip()) {
            status = Component.translatable("voidcraft.armory.status.no_ship");
            colour = 0xFFFF8A2A;
        } else if (menu.demandedWatts() > 0 && menu.servedWatts() == 0) {
            status = Component.translatable("voidcraft.armory.status.no_power");
            colour = 0xFFFF5A3A;
        } else if (menu.servedWatts() > 0) {
            status = Component.translatable("voidcraft.armory.status.charging", menu.servedWatts(),
                    menu.demandedWatts());
            colour = 0xFF4FD8FF;
        } else {
            status = Component.translatable("voidcraft.armory.status.idle");
            colour = 0xFF8AE07A;
        }
        graphics.drawString(font, status, x + 8, y + 64, colour, false);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
        renderTooltip(graphics, mouseX, mouseY);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        graphics.drawString(font, title, titleLabelX, titleLabelY, 0xFFE8F2F8, false);
        graphics.drawString(font, playerInventoryTitle, inventoryLabelX, inventoryLabelY, 0xFF9FB8C8, false);
    }
}
